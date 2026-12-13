package com.jack.bigphoneplayer.uitest;
import android.app.*;
import android.animation.ValueAnimator;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.lang.reflect.*;
import java.util.List;

public class UiChecks extends Instrumentation {
    int checks=0;
    private volatile Activity foregroundActivity;
    private volatile Activity hintSeenOn;

    @Override public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        foregroundActivity = activity;
        // startActivitySync can return after a short animation is already over.
        // Observe the rendered frames from resume instead of sampling after launch.
        if (activity.getClass().getName().endsWith(".MainActivity")) {
            View header = (View) uncheckedField(activity, "sourceHeader");
            header.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (header.isShown() && (Float) uncheckedField(header, "hintAlpha") > 0) {
                        hintSeenOn = activity;
                        header.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    return true;
                }
            });
        }
    }

    @Override public void callActivityOnPause(Activity activity) {
        if (foregroundActivity == activity) foregroundActivity = null;
        super.callActivityOnPause(activity);
    }

    Object field(Object o,String name) throws Exception { Field f=o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o); }
    Object uncheckedField(Object o,String name) { try{return field(o,name);}catch(Exception e){throw new RuntimeException(e);} }
    void ui(Runnable r) throws Exception { Throwable[] error={null}; runOnMainSync(()->{try{r.run();}catch(Throwable t){error[0]=t;}}); if(error[0]!=null)throw new Exception(error[0]); }
    void check(boolean value,String message) { checks++; if(!value)throw new AssertionError(message); }
    Rect rect(View v) { Rect r=new Rect(); if(!v.getGlobalVisibleRect(r))r.setEmpty(); return r; }
    boolean hasScroll(View v) { if(v instanceof ScrollView)return true; if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)if(hasScroll(((ViewGroup)v).getChildAt(i)))return true; return false; }
    void settle() throws Exception { waitForIdleSync(); Thread.sleep(350); }
    Activity open() { return startActivitySync(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName("com.jack.bigphoneplayer","com.jack.bigphoneplayer.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK)); }
    void tap(View row,float x,float y) throws Exception {
        ui(()->{long t=SystemClock.uptimeMillis(); MotionEvent d=MotionEvent.obtain(t,t,0,x,y,0),u=MotionEvent.obtain(t,t+40,1,x,y,0); row.dispatchTouchEvent(d);row.dispatchTouchEvent(u);d.recycle();u.recycle();}); settle();
    }
    void doubleTap(View root,float x,float y) throws Exception {
        ui(()->{long t=SystemClock.uptimeMillis();for(int i=0;i<2;i++){
            MotionEvent down=MotionEvent.obtain(t+i*100,t+i*100,MotionEvent.ACTION_DOWN,x,y,0);
            MotionEvent up=MotionEvent.obtain(t+i*100,t+i*100+40,MotionEvent.ACTION_UP,x,y,0);
            root.dispatchTouchEvent(down);root.dispatchTouchEvent(up);down.recycle();up.recycle();
        }});settle();
    }
    private void shell(String command) throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                 getUiAutomation().executeShellCommand(command))) {
            byte[] buffer = new byte[1024];
            while (output.read(buffer) != -1) { /* Wait for the command to finish. */ }
        }
    }

    private Activity reopenFromHome() throws Exception {
        shell("input keyevent KEYCODE_HOME");
        for (int attempt = 0; attempt < 30 && foregroundActivity != null; attempt++) {
            Thread.sleep(100);
        }
        check(foregroundActivity == null, "Home did not pause the player activity");
        int launchFlags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED;
        shell("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
            + " -f " + launchFlags + " -n com.jack.bigphoneplayer/.MainActivity");
        for (int attempt = 0; attempt < 30 && foregroundActivity == null; attempt++) {
            Thread.sleep(100);
        }
        Activity player = foregroundActivity;
        check(player != null, "Launcher did not bring the player to the foreground");
        settle();
        return player;
    }

    private void fixtureState(int state) throws Exception {
        shell("am broadcast --include-stopped-packages -n com.jack.bigphoneplayer.uitest/.TestMediaSource --ei state " + state);
    }

    private void requireTrack(Activity activity, String expected) throws Exception {
        TextView track = (TextView) field(activity, "title");
        for (int attempt = 0; attempt < 20 && !expected.contentEquals(track.getText()); attempt++) {
            waitForIdleSync();
            Thread.sleep(100);
        }
        check(expected.contentEquals(track.getText()), "Expected " + expected + ", saw " + track.getText());
    }

    private void swipeSource(Activity activity, boolean left) throws Exception {
        Rect sourceBounds = rect((View) field(activity, "source"));
        float distance = sourceBounds.width() * (left ? -0.25f : 0.25f);
        swipe(activity, sourceBounds.centerX() - distance, sourceBounds.centerY(), distance * 2);
    }

    private void swipe(Activity activity, float startX, float y, float distance) throws Exception {
        View root = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
        Rect rootBounds = rect(root);
        ui(() -> {
            long time = SystemClock.uptimeMillis();
            int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
            for (int i = 0; i < actions.length; i++) {
                float x = startX - rootBounds.left + i * distance / 2;
                MotionEvent event = MotionEvent.obtain(time, time + i * 150, actions[i], x, y - rootBounds.top, 0);
                root.dispatchTouchEvent(event);
                event.recycle();
            }
        });
    }

    private void verifySourceSelection(Activity previousActivity) throws Exception {
        Context target = getTargetContext();
        ComponentName listener = new ComponentName(target, "com.jack.bigphoneplayer.MediaListener");
        ui(previousActivity::finish);
        shell("cmd notification allow_listener " + listener.flattenToString());
        MediaSession[] paused = new MediaSession[1];
        try {
            ui(() -> paused[0] = TestMediaSource.create(target, TestMediaSource.PAUSED_TRACK, PlaybackState.STATE_PAUSED));
            fixtureState(PlaybackState.STATE_PLAYING);
            Activity player = open();
            View header = (View) field(player, "sourceHeader");
            for (int attempt = 0; attempt < 40 && hintSeenOn != player; attempt++) {
                Thread.sleep(50);
            }
            check(hintSeenOn == player, "Opening did not show the header swipe hint");
            requireTrack(player, TestMediaSource.PLAYING_TRACK);
            View source = (View) field(player, "source");
            settle();
            LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) source.getLayoutParams();
            float density = player.getResources().getDisplayMetrics().density;
            check(source.getHeight() == Math.round(48 * density), "Source pill height changed");
            check(source.getWidth() > (header.getWidth() - header.getPaddingLeft() - header.getPaddingRight() - layout.leftMargin) / 2,
                "Source pill did not get wider");
            Rect headerBounds = rect(header), pageBounds = rect((View) field(player, "playerPage"));
            check(headerBounds.left == pageBounds.left && headerBounds.right == pageBounds.right && headerBounds.top == pageBounds.top,
                "Header does not span the full top of the player");
            int edgeInset = Math.round(4 * density);
            float travel = headerBounds.width() * .25f;

            swipe(player, headerBounds.left + edgeInset, headerBounds.centerY(), travel);
            requireTrack(player, TestMediaSource.PAUSED_TRACK);
            swipe(player, headerBounds.left + travel, headerBounds.centerY(), travel);
            requireTrack(player, TestMediaSource.PLAYING_TRACK);
            swipe(player, headerBounds.right - edgeInset, headerBounds.centerY(), -travel);
            requireTrack(player, TestMediaSource.PAUSED_TRACK);
            swipeSource(player, true);
            requireTrack(player, TestMediaSource.PLAYING_TRACK);
            swipe(player, headerBounds.centerX(), headerBounds.top + edgeInset, -travel);
            requireTrack(player, TestMediaSource.PAUSED_TRACK);
            swipe(player, headerBounds.centerX(), headerBounds.bottom + edgeInset, -travel);
            requireTrack(player, TestMediaSource.PAUSED_TRACK);
            settle();
            check(player.hasWindowFocus(), "Swiping opened the source picker");
            View root = ((ViewGroup) player.findViewById(android.R.id.content)).getChildAt(0);
            Rect rootBounds = rect(root), sourceBounds = rect(source);
            tap(root, sourceBounds.centerX() - rootBounds.left, sourceBounds.centerY() - rootBounds.top);
            check(!player.hasWindowFocus(), "Tapping the source pill did not open the picker");
            shell("input keyevent KEYCODE_BACK");
            settle();
            for (int attempt = 0; attempt < 20 && (Float) field(header, "hintAlpha") > 0; attempt++) {
                Thread.sleep(100);
            }
            check((Float) field(header, "hintAlpha") == 0, "The header swipe hint did not fade out");

            MediaSessionManager manager = target.getSystemService(MediaSessionManager.class);
            MediaController playing = null;
            for (MediaController controller : manager.getActiveSessions(listener)) {
                if (controller.getPackageName().equals(getContext().getPackageName())) playing = controller;
            }
            check(playing != null && playing.getPlaybackState().getState() == PlaybackState.STATE_PLAYING,
                "Swiping interrupted the playing source");
            check(paused[0].getController().getPlaybackState().getState() == PlaybackState.STATE_PAUSED,
                "Swiping started the paused source");
            check(playing.getExtras() == null && paused[0].getController().getExtras() == null,
                "Swiping sent a playback command");

            player = reopenFromHome();
            check(playing.getPlaybackState().getState() == PlaybackState.STATE_PLAYING,
                "The playing fixture stopped while the player was in the background");
            requireTrack(player, TestMediaSource.PLAYING_TRACK);

            swipeSource(player, true);
            requireTrack(player, TestMediaSource.PAUSED_TRACK);
            ui(player::finish);
            Activity reopened = open();
            requireTrack(reopened, TestMediaSource.PLAYING_TRACK);
            verifyWiredProtection(reopened, playing);
        } finally {
            if (paused[0] != null) ui(paused[0]::release);
            fixtureState(PlaybackState.STATE_NONE);
            shell("cmd notification disallow_listener " + listener.flattenToString());
        }
    }

    private void verifyWiredProtection(Activity activity, MediaController source) throws Exception {
        Object monitor = field(field(activity, "hub"), "wired");
        Method loss = monitor.getClass().getDeclaredMethod("lost", String.class);
        Method record = monitor.getClass().getDeclaredMethod("record", boolean.class);
        Method stop = monitor.getClass().getDeclaredMethod("stopRecording");
        for (Method action : new Method[]{loss, record, stop}) action.setAccessible(true);
        // Simulate the route edge only. Commands and callbacks use a real media session.
        ui(() -> {
            try {
                record.invoke(monitor, true);
                loss.invoke(monitor, "test loss");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        check(source.getPlaybackState().getState() == PlaybackState.STATE_PLAYING,
            "Diagnostic bypass sent Pause");
        ui(() -> {
            try {
                stop.invoke(monitor);
                record.invoke(monitor, false);
                loss.invoke(monitor, "test loss");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        Method report = monitor.getClass().getDeclaredMethod("report");
        report.setAccessible(true);
        for (int i = 0; i < 30 && source.getPlaybackState().getState() != PlaybackState.STATE_PAUSED; i++)
            Thread.sleep(50);
        check(source.getPlaybackState().getState() == PlaybackState.STATE_PAUSED,
            "Route loss did not pause the fixture " + report.invoke(monitor));
        fixtureState(PlaybackState.STATE_PLAYING);
        settle();
        check(source.getPlaybackState().getState() == PlaybackState.STATE_PAUSED,
            "An external restart escaped the guard " + report.invoke(monitor));
        ui(() -> ((View)uncheckedField(activity, "toggle")).performClick());
        settle();
        check(source.getPlaybackState().getState() == PlaybackState.STATE_PLAYING,
            "Explicit Play did not override protection " + report.invoke(monitor));
    }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            getTargetContext().getSharedPreferences("appearance",0).edit().putInt("theme",0).putBoolean("grayscale_art",false).putBoolean("text_only_art",false).putBoolean("compact_clock",false).commit();
            Activity a=open(); settle();
            View previous=(View)field(a,"previous"),toggle=(View)field(a,"toggle"),next=(View)field(a,"next");
            View emptyCover=(View)field(a,"artwork");
            check(!hasScroll((View)field(a,"playerPage")),"Player page contains a scroll container");
            check(((TextView)field(a,"title")).getText().length()==0&&((TextView)field(a,"artist")).getText().length()==0,"Empty player shows outside metadata");
            check("No player found".contentEquals(((TextView)field(emptyCover,"loading")).getText()),"Empty cover lacks no-player message");
            check(((ImageView)field(emptyCover,"image")).getDrawable()==null,"Empty player retains cover art");
            check(field(field(a,"title"),"animation")==null,"Empty player starts a marquee");
            Activity initial=a;
            ui(()->{
                ((View)uncheckedField(initial,"metadataPanel")).setVisibility(View.VISIBLE);
            });settle();
            Rect p0=rect(previous),t0=rect(toggle),n0=rect(next);
            TextView clock=(TextView)field(a,"timing"),total=(TextView)field(a,"totalTime");
            check(rect(clock).height()==clock.getHeight()&&rect(total).height()==total.getHeight(),"Larger time display clipped in normal player layout");
            check(rect(clock).bottom<p0.top,"Raised playback row covers visible time display: clock="+rect(clock)+", previous="+p0+", dock="+rect((View)field(a,"controlsDock")));
            TextView title=(TextView)field(a,"title"),artist=(TextView)field(a,"artist");
            View cover=(View)field(a,"artwork"),dock=(View)field(a,"controlsDock");
            int titleHeight=title.getHeight(),artistHeight=artist.getHeight(),coverSize=cover.getHeight();
            ui(()->{title.setText("A very long song title that must remain on one line and scroll through completely twice without moving the controls");artist.setText("An extremely long artist name with extra collaborators that must also scroll twice");});settle();
            check(p0.equals(rect(previous))&&t0.equals(rect(toggle))&&n0.equals(rect(next)),"Long metadata moved transport controls");
            check(title.getLineCount()==1&&artist.getLineCount()==1,"Metadata wrapped");
            check(title.getHeight()==titleHeight&&artist.getHeight()==artistHeight,"Metadata line height changed");
            Method show=cover.getClass().getDeclaredMethod("showArtwork",Bitmap.class,boolean.class);show.setAccessible(true);
            ui(()->{try{show.invoke(cover,null,true);}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(cover.getHeight()==coverSize&&cover.getWidth()==coverSize,"Loading changed square aspect ratio");
            check(((ViewGroup)cover).getChildAt(0).getVisibility()==View.INVISIBLE&&((ViewGroup)cover).getChildAt(1).getVisibility()==View.VISIBLE,"Loading did not replace art");
            check(p0.equals(rect(previous))&&t0.equals(rect(toggle)),"Loading moved controls");
            ui(()->{try{show.invoke(cover,Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888),false);title.setText("");artist.setText("");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(title.getHeight()==titleHeight&&artist.getHeight()==artistHeight,"Empty metadata changed line height");
            check(p0.equals(rect(previous))&&t0.equals(rect(toggle))&&n0.equals(rect(next)),"Empty metadata/art moved controls");
            ui(()->title.setText("A second very long metadata value that should animate twice and then remain ellipsized in one reserved line"));settle();
            ValueAnimator animator=(ValueAnimator)field(title,"animation");check(animator!=null,"Overflow did not start scrolling");
            Bitmap[] frames=new Bitmap[2];
            ui(()->{
                animator.setCurrentPlayTime(animator.getDuration()-1);
                frames[0]=Bitmap.createBitmap(title.getWidth(),title.getHeight(),Bitmap.Config.ARGB_8888);
                title.draw(new Canvas(frames[0]));
                animator.end();
                frames[1]=Bitmap.createBitmap(title.getWidth(),title.getHeight(),Bitmap.Config.ARGB_8888);
                title.draw(new Canvas(frames[1]));
            });settle();
            int different=0,pixels=frames[0].getWidth()*frames[0].getHeight();
            for(int y=0;y<frames[0].getHeight();y++)for(int x=0;x<frames[0].getWidth();x++)
                if(frames[0].getPixel(x,y)!=frames[1].getPixel(x,y))different++;
            check(different<pixels*.02,"Final scrolling copy jumped when changing to the static line");
            frames[0].recycle();frames[1].recycle();
            check(field(title,"animation")==null,"Scrolling did not finish");
            ui(()->title.setText(title.getText().toString()));settle();
            check(field(title,"animation")==null,"Equal metadata restarted completed scrolling");
            int[] hits={0}; ui(()->{toggle.setEnabled(true);toggle.setOnClickListener(v->hits[0]++);});
            Rect button=new Rect(); toggle.getDrawingRect(button); ((ViewGroup)dock).offsetDescendantRectToMyCoords(toggle,button);
            float density=a.getResources().getDisplayMetrics().density;
            @SuppressWarnings("unchecked") List<Rect> areas=(List<Rect>)field(dock,"hitAreas");
            Rect hit=areas.get(1);
            check(hit.left==button.left&&hit.right==button.right,"Target changed horizontal bounds");
            check(hit.top==Math.max(0,button.top-button.height()),"Top target is not one button height");
            check(hit.bottom==Math.min(dock.getHeight(),button.bottom+button.height()),"Bottom target is not clamped at player boundary");
            tap(dock,button.centerX(),button.top-button.height()*.9f);check(hits[0]==1,"Top vertical touch extension failed");
            tap(dock,button.centerX(),Math.min(hit.bottom-1,button.bottom+button.height()*.9f));check(hits[0]==2,"Bottom vertical touch extension failed");
            tap(dock,button.left-2*density,button.top-button.height()*.9f);check(hits[0]==2,"Hitbox extended horizontally");
            tap(dock,button.centerX(),hit.top-1);check(hits[0]==2,"Hitbox exceeded vertical allowance");
            View playerTab=(View)field(a,"playerTab"),settingsTab=(View)field(a,"settingsTab");
            check(rect(dock).bottom<=rect(playerTab).top&&rect(dock).bottom<=rect(settingsTab).top,"Targets overlap navigation tabs");
            View root=((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0);
            Rect global=rect(toggle),rootRect=rect(root);
            tap(root,global.centerX()-rootRect.left,global.top-rootRect.top-toggle.getHeight()*.8f);
            check(hits[0]==3,"Overlay did not route an expanded tap through the real player hierarchy");
            int[] tabHits={0};ui(()->settingsTab.setOnClickListener(v->tabHits[0]++));
            Rect tabRect=rect(settingsTab);tap(root,tabRect.centerX()-rootRect.left,tabRect.centerY()-rootRect.top);
            check(tabHits[0]==1&&hits[0]==3,"Transport stole Settings tap");
            Method hint=dock.getClass().getDeclaredMethod("showTouchHints");hint.setAccessible(true);
            ui(()->{try{hint.invoke(dock);}catch(Exception e){throw new RuntimeException(e);}});settle();
            check((Float)field(dock,"hintAlpha")>0,"Opening hint did not show");Thread.sleep(1400);
            check((Float)field(dock,"hintAlpha")==0,"Opening hint did not fade out");
            Method presentation=cover.getClass().getDeclaredMethod("setPresentation",boolean.class,boolean.class);presentation.setAccessible(true);
            Method content=cover.getClass().getDeclaredMethod("showContent",Bitmap.class,boolean.class,boolean.class,String.class,String.class,String.class);content.setAccessible(true);
            ImageView coverImage=(ImageView)field(cover,"image"); View label=(View)field(cover,"label");
            Bitmap red=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888);red.eraseColor(Color.RED);
            check(coverImage.getColorFilter()==null,"Artwork has an unexpected grayscale filter");
            ui(()->{try{presentation.invoke(cover,true,false);content.invoke(cover,red,false,true,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(label.getVisibility()==View.VISIBLE&&coverImage.getDrawable()==null&&coverImage.getVisibility()!=View.VISIBLE,"Text mode exposes artwork");
            ui(()->{try{content.invoke(cover,red,true,true,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(label.getVisibility()==View.VISIBLE&&((View)field(cover,"loading")).getVisibility()==View.GONE,"Buffering hid text label");
            check("Artist".contentEquals(((TextView)field(cover,"labelArtist")).getText())&&"Album".contentEquals(((TextView)field(cover,"labelAlbum")).getText())&&"Song".contentEquals(((TextView)field(cover,"labelSong")).getText()),"Label metadata/order incorrect");
            ui(()->{try{content.invoke(cover,red,false,true,"","","");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check("Unknown album".contentEquals(((TextView)field(cover,"labelAlbum")).getText()),"Missing album fallback absent");
            ui(()->{try{presentation.invoke(cover,false,false);content.invoke(cover,red,false,true,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(coverImage.getColorFilter()==null&&coverImage.getDrawable()!=null,"Color mode did not restore artwork");
            ui(()->{try{content.invoke(cover,red,false,false,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(coverImage.getDrawable()==null&&label.getVisibility()==View.GONE&&((TextView)field(cover,"labelSong")).length()==0,"Lost player did not scrub stale art/label");
            // Gesture events traverse the overlay and artwork's real view hierarchy.
            ui(()->{title.setText("");artist.setText("");});settle();
            Rect artBounds=rect(cover);float artX=artBounds.centerX()-rootRect.left,artY=artBounds.centerY()-rootRect.top;
            tap(root,artX,artY);
            check(!(Boolean)field(a,"textOnlyArt"),"Single artwork tap changed mode");
            doubleTap(root,artX,artY);
            check((Boolean)field(a,"textOnlyArt"),"Normal did not cycle to text-only");
            check(cover.getHeight()==coverSize&&cover.getWidth()==coverSize,"Gesture changed artwork dimensions");
            check(((Switch)field(a,"textOnlyOption")).isChecked(),"Settings did not follow the gesture");
            check(getTargetContext().getSharedPreferences("appearance",0).getBoolean("text_only_art",false),"Gesture choice was not saved");
            doubleTap(root,artX,artY);
            check(!(Boolean)field(a,"textOnlyArt"),"Text-only did not cycle back to normal");
            check(!((Switch)field(a,"textOnlyOption")).isChecked(),"Settings did not return to normal");
            Method showTab=a.getClass().getDeclaredMethod("showTab",boolean.class);showTab.setAccessible(true);
            final Activity reopen=a;
            ui(()->{try{showTab.invoke(reopen,true);}catch(Exception e){throw new RuntimeException(e);}});settle();
            check((Boolean)field(a,"settingsVisible"),"Could not open Settings before reopening test");
            a = reopenFromHome();
            check(!(Boolean)field(a,"settingsVisible")&&((View)field(a,"playerPage")).getVisibility()==View.VISIBLE,"Reopening app did not return to Player");
            getTargetContext().getSharedPreferences("appearance",0).edit().putBoolean("grayscale_art",true).putBoolean("text_only_art",true).putBoolean("compact_clock",true).commit();
            final Activity beforeCompact=a;ui(beforeCompact::finish);settle();a=open();settle();
            View compactCover=(View)field(a,"artwork");TextClock bigClock=(TextClock)field(a,"wallClock");
            check((Boolean)field(a,"textOnlyArt")&&(Boolean)field(a,"compactClock"),"Display choices did not persist");
            check(!getTargetContext().getSharedPreferences("appearance",0).contains("grayscale_art"),"Legacy grayscale option was not removed");
            check(bigClock.getVisibility()==View.VISIBLE&&rect(bigClock).height()>0&&bigClock.getTextSize()>clock.getTextSize(),"Compact mode clock is not large/visible");
            check(compactCover.getHeight()<compactCover.getWidth()&&Math.abs(compactCover.getHeight()-112*density)<=1,"Compact album block is not shortened");
            check(((View)field(a,"title")).getVisibility()==View.GONE&&((View)field(a,"artist")).getVisibility()==View.GONE&&((View)field(a,"progress")).getVisibility()==View.VISIBLE,"Compact mode must hide duplicate labels and keep track progress");
            check(!hasScroll((View)field(a,"playerPage")),"Compact page scrolls");
            check(p0.equals(rect((View)field(a,"previous"))),"Compact mode moved transport controls");
            check("h:mm".contentEquals(bigClock.getFormat12Hour())&&"HH:mm".contentEquals(bigClock.getFormat24Hour()),"Clock does not honor both system formats");
            Method compactContent=compactCover.getClass().getDeclaredMethod("showContent",Bitmap.class,boolean.class,boolean.class,String.class,String.class,String.class);compactContent.setAccessible(true);
            ui(()->{try{compactContent.invoke(compactCover,red,false,true,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            View compactRoot=((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0);Rect compactRootRect=rect(compactRoot),compactArtRect=rect(compactCover);
            doubleTap(compactRoot,compactArtRect.centerX()-compactRootRect.left,compactArtRect.centerY()-compactRootRect.top);
            check((Boolean)field(a,"textOnlyArt")&&getTargetContext().getSharedPreferences("appearance",0).getBoolean("text_only_art",false),"Compact mode accepted the cycling gesture");
            check(!((Switch)field(a,"textOnlyOption")).isEnabled(),"Compact mode left text display switch enabled");
            check(((View)field(compactCover,"label")).getVisibility()==View.VISIBLE&&((ImageView)field(compactCover,"image")).getDrawable()==null,"Compact layout exposes cover");
            ui(()->{try{compactContent.invoke(compactCover,red,true,true,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check(((View)field(compactCover,"label")).getVisibility()==View.VISIBLE&&((View)field(compactCover,"loading")).getVisibility()==View.GONE,"Buffering hid compact label");
            ui(()->{try{compactContent.invoke(compactCover,red,true,false,"Artist","Album","Song");}catch(Exception e){throw new RuntimeException(e);}});settle();
            check("No player found".contentEquals(((TextView)field(compactCover,"loading")).getText())&&((View)field(compactCover,"label")).getVisibility()==View.GONE,"No-player state did not override compact label");
            Class<?> queueClass=Class.forName("com.jack.bigphoneplayer.QueuePreload");
            Constructor<?> queueConstructor=queueClass.getDeclaredConstructor();queueConstructor.setAccessible(true);
            Object cache=queueConstructor.newInstance();
            Method update=queueClass.getDeclaredMethod("update",java.util.List.class,long.class),match=queueClass.getDeclaredMethod("match",long.class,String.class),clear=queueClass.getDeclaredMethod("clear");
            update.setAccessible(true);match.setAccessible(true);clear.setAccessible(true);
            android.media.MediaDescription d1=new android.media.MediaDescription.Builder().setMediaId("one").setTitle("One").build();
            android.media.MediaDescription d2=new android.media.MediaDescription.Builder().setMediaId("two").setTitle("Two").setIconBitmap(red).build();
            java.util.List<android.media.session.MediaSession.QueueItem> queue=java.util.Arrays.asList(new android.media.session.MediaSession.QueueItem(d1,1),new android.media.session.MediaSession.QueueItem(d2,2));
            update.invoke(cache,queue,1L);
            check(match.invoke(cache,1L,"two")==null,"Upcoming track shown before transition");
            update.invoke(cache,queue,2L);
            check(match.invoke(cache,2L,"two")==d2,"Matching upcoming track was not preloaded");
            check(match.invoke(cache,2L,"one")==null&&match.invoke(cache,1L,"two")==null&&match.invoke(cache,2L,null)==null,"Unverified queue identity exposed stale track");
            clear.invoke(cache);check(match.invoke(cache,2L,"two")==null,"Source change retained queued data");
            getTargetContext().getSharedPreferences("appearance",0).edit().putBoolean("grayscale_art",false).putBoolean("text_only_art",false).putBoolean("compact_clock",false).commit();
            String[] names={"AMOLED","Midnight","Paper","Amber","Rose","Ocean","Violet","Monochrome","Cloud"};int[] backgrounds={0xff000000,0xff0b1326,0xfffaf8f2,0xff171109,0xff1b1019,0xff071a20,0xff151022,0xff080808,0xfff3f7ff};
            for(int i=1;i<=names.length;i++) {
                getTargetContext().getSharedPreferences("appearance",0).edit().putInt("theme",i).commit();
                final Activity old=a;ui(old::finish);settle();a=open();settle();
                Object palette=field(a,"palette");Field name=palette.getClass().getField("name");
                check(names[i-1].equals(name.get(palette)),"Theme selection did not persist");
                View themedRoot=((ViewGroup)a.findViewById(android.R.id.content)).getChildAt(0);
                check(((ColorDrawable)themedRoot.getBackground()).getColor()==backgrounds[i-1],"Theme background not applied");
            }
            verifySourceSelection(a);
            result.putString("ui_checks","passed");result.putInt("checks",checks);finish(Activity.RESULT_OK,result);
        } catch(Throwable t) { result.putString("ui_checks","FAILED");result.putString("failure",android.util.Log.getStackTraceString(t));result.putInt("checks",checks);finish(Activity.RESULT_CANCELED,result); }
    }
}
