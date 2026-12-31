package ru.m65.player.r53beta;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.WindowInsets;

import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

   
                                                                                                             
                                                                                           
   
class PhoneView extends View {
    static final float W = 132, H = 176, NAV = 32, SOFT_Y = 158, LIST_TOP = 18;
    static final int PLAYER = 0, PLAYLIST = 1, FILES = 2, ABOUT = 3, VOLUME = 4, SETTINGS = 5, PROPERTIES = 6;
    static final int REEL_FRAME_MS = 200;                                                        
    static final String[] BG_FILES = BackgroundCatalog.FILES;
    static final String[] BG_NAMES = BackgroundCatalog.NAMES;
    static final int BG_CUSTOM = BackgroundCatalog.CUSTOM;

    final MainActivity act;
    final Bitmap[] bg = new Bitmap[BG_FILES.length];
    final Bitmap[] reel = new Bitmap[4];
    Bitmap volumeBell;
    int volumeReturnMode = PLAYER;
    int settingsReturnMode = PLAYER;
    final float[] volumeTicks = {112, 98, 86, 74, 62};
    Bitmap icMid, icMmf, icWav, icAmr, icUnk, icFolder, icFolderHeader, icMmc, bar, select, phoneImg, icPlayer;
                                                                                                             
                                                                                                               
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    final Typeface font, fontPlain;

    float scale = 1, ox = 0, oy = 0;
    int insetL, insetT, insetR, insetB;

    int mode = PLAYER;
    int reelFrame = 0;
    float scrollY = 0;
    int selected = -1;                                             

                   
    File dir;
    int shortcutCount;
                                                                                 
    private java.util.HashSet<String> knownDirectories = new java.util.HashSet<>();
    private final java.util.concurrent.ExecutorService folderExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "sgmp-folder-io");
            t.setDaemon(true);
            return t;
        });
    private java.util.concurrent.Future<?> folderTask;
    private int folderGeneration = 0;
    private boolean folderLoading = false;
    private boolean hideListWhileLoading;
    private final FolderTouchGate folderTouch = new FolderTouchGate();
    private boolean searchActive = false;
    private String searchText = "";
    private int searchLastFound = -1;
    private Thread fileScan;
    private volatile int fileScanFound;
    private int fileScanPrepared, fileScanTotal;
    private boolean fileScanAdding;

    private static final class FolderPosition {
        final String path;
        final float scroll;
        FolderPosition(String path, float scroll) { this.path = path; this.scroll = scroll; }
    }
    private final java.util.LinkedHashMap<File, FolderPosition> folderPositions =
            new java.util.LinkedHashMap<File, FolderPosition>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<File, FolderPosition> e) {
            return size() > 64;
        }
    };
    private static final float MMC_ROW_WIDTH = 12f, MMC_HEADER_WIDTH = 14.5f;
    List<File> roots = new ArrayList<File>();
    File[] entries = new File[0];

                 
    String[] menuItems;
    Runnable[] menuActions;
    Runnable menuBack;
    int menuChecked = -1;
    boolean[] menuChecks = null;                                                      
    boolean[] menuOn = null;                     
    boolean deletePlaylistPending;
    private String deleteFolderPending;
    private List<String> deleteFilesPending;
    private boolean filesBulkSelection;
    boolean playlistBulkSelection;                                                            
    String message;
    long messageUntil;

    PhoneView(MainActivity a) {
        super(a);
        act = a;
                                                                                              
        Typeface medium = null;
        if (Build.VERSION.SDK_INT >= 28) {
            try { medium = Typeface.create(Typeface.create("sans-serif-condensed", Typeface.NORMAL), 500, false); } catch (Throwable e) { }
        }
        font = medium != null ? medium : Typeface.create("sans-serif-condensed", Typeface.BOLD);
        fontPlain = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
        for (int i = 0; i < 4; i++) reel[i] = load("ui/reel" + i + ".png");
        icMid = load("ui/ic_mid.png");
        icMmf = load("ui/ic_mmf.png");
        icWav = load("ui/ic_wav.png");
        icAmr = load("ui/ic_amr.png");
        icUnk = load("ui/ic_unknown.png");
        icFolder = load("ui/ic_folder.png");
        icFolderHeader = load("ui/ic_folder_header.png");
        icMmc = load("ui/ic_mmc.png");
        bar = load("ui/bar.png");
        select = load("ui/select.png");
        phoneImg = load("ui/phone.png");
        icPlayer = load("ui/ic_player.png");
        volumeBell = load("ui/volume_bell.png");
        setFocusableInTouchMode(true);
        setOnApplyWindowInsetsListener(new OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                                                                   
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = in.getInsetsIgnoringVisibility(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    insetL = bars.left;
                    insetT = bars.top;
                    insetR = bars.right;
                    insetB = bars.bottom;
                } else if (!searchActive) {
                    insetL = in.getSystemWindowInsetLeft();
                    insetT = in.getSystemWindowInsetTop();
                    insetR = in.getSystemWindowInsetRight();
                    insetB = in.getSystemWindowInsetBottom();
                }
                layoutScreen(getWidth(), getHeight());
                return in;
            }
        });
        post(ticker);
    }

    private Bitmap load(String name) {
        try {
            InputStream in = act.getAssets().open(name);
            Bitmap b = BitmapFactory.decodeStream(in);
            in.close();
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap background() {
        int i = act.background;
        if (i == BG_CUSTOM) {
            if (customBg == null && act.bgPath != null && !customFailed) {
                customBg = decodeScaled(act.bgPath, 600);
                customFailed = customBg == null;
            }
            if (customBg != null) return customBg;
            i = 0;
        }
        if (i < 0 || i >= bg.length) i = 0;
        if (bg[i] == null) bg[i] = load("ui/" + BG_FILES[i]);
        return bg[i];
    }

                                                             
    private Bitmap customBg;
    private boolean customFailed;

                                                                                         
    static Bitmap decodeScaled(String path, int minSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sm = Math.min(o.outWidth, o.outHeight), k = 1;
            while (sm / (k * 2) >= minSide) k *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = k;
            return BitmapFactory.decodeFile(path, o2);
        } catch (Throwable e) {
            return null;
        }
    }

                                                                                                 
    private void bitmapCrop(Canvas c, Bitmap b, float x, float y, float w, float h) {
        if (b == null) return;
        float bw = b.getWidth(), bh = b.getHeight();
        float k = Math.max(w / bw, h / bh);
        float sw = w / k, sh = h / k;
        Rect src = new Rect((int) ((bw - sw) / 2), (int) ((bh - sh) / 2), (int) ((bw + sw) / 2), (int) ((bh + sh) / 2));
        p.setColor(Color.WHITE);
        c.drawBitmap(b, src, new RectF(x, y, x + w, y + h), p);
    }

                                                                         
    private final java.util.HashMap<String, Bitmap> thumbs = new java.util.HashMap<String, Bitmap>();
    private final java.util.HashSet<String> thumbPending = new java.util.HashSet<String>();
    private final java.util.concurrent.ExecutorService thumbExec = java.util.concurrent.Executors.newSingleThreadExecutor();

    private Bitmap thumb(final String path) {
        synchronized (thumbs) {
            if (thumbs.containsKey(path)) return thumbs.get(path);
            if (thumbPending.contains(path)) return null;
            thumbPending.add(path);
            if (thumbs.size() > 200) thumbs.clear();
        }
        thumbExec.execute(new Runnable() {
            public void run() {
                Bitmap b = decodeScaled(path, 64);
                synchronized (thumbs) { thumbs.put(path, b); thumbPending.remove(path); }
                postInvalidate();
            }
        });
        return null;
    }

    static boolean isImage(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".bmp");
    }

    boolean pickImage = false;                                                       

    private final Runnable ticker = new Runnable() {
        public void run() {
            Playback pb = act.playback;
            if (pb != null && pb.active && !pb.paused && !pb.preparing && !pb.usesMa7MmfSoundClock())
                reelFrame = (int) ((pb.elapsedMs() / REEL_FRAME_MS) % 4);
            act.updateService();
            invalidate();
            postDelayed(this, 50);
        }
    };

    void onResumeRefresh() {
        if (mode == FILES) {
            if (fileScan == null && !folderLoading) { rememberFolderPosition(); openDir(dir); }
        }
        invalidate();
    }

                                                                              
    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutScreen(w, h);
    }

    void layoutScreen(int w, int h) {
        if (w <= 0 || h <= 0) return;
                                                                                                             
        float l = 0, r = 0, t = 0, b = 0;
                                                                            
                                                            
        float aw = w - l - r;
        float ah = h - t - b;
        scale = Math.min(aw / W, ah / (H + NAV));
        ox = l + (aw - W * scale) / 2;
        oy = t + (ah - (H + NAV) * scale) / 2;
        if (searchActive) oy = t;                                       
        invalidate();
        act.positionSearchEditor();
    }

                                                                                       
    private boolean whiteSkin() { return act.background == BackgroundCatalog.SIEMENS; }
    private int fg() { return whiteSkin() ? Color.rgb(16, 32, 72) : Color.WHITE; }

    private void text(Canvas c, String s, float x, float y, float size, int color, boolean bold, Paint.Align align, float maxW) {
        p.setTypeface(bold ? font : fontPlain);
        try { p.setLetterSpacing(0.03f); } catch (Throwable e) { }                                      
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        if (maxW > 0 && p.measureText(s) > maxW) {
            while (s.length() > 1 && p.measureText(s + "…") > maxW) s = s.substring(0, s.length() - 1);
            s = s + "…";
        }
        c.drawText(s, x, y, p);
    }

    private void bitmap(Canvas c, Bitmap b, float x, float y, float w, float h) {
        if (b == null) return;
        p.setColor(Color.WHITE);
        c.drawBitmap(b, null, new RectF(x, y, x + w, y + h), p);
    }

    private android.graphics.Shader barShaderCache;
    private float barShaderY = -1;

                                                                                                    
    private android.graphics.Shader barShader(float y, float h) {
        if (barShaderCache == null || barShaderY != y) {
            int[] cols = {Color.rgb(0x51, 0xb0, 0xee), Color.rgb(0x42, 0xaa, 0xed), Color.rgb(0x32, 0xa3, 0xec),
                    Color.rgb(0x20, 0x9c, 0xeb), Color.rgb(0x0f, 0x95, 0xea), Color.rgb(0x06, 0x8f, 0xea),
                    Color.rgb(0x06, 0x82, 0xdf), Color.rgb(0x06, 0x79, 0xd3), Color.rgb(0x06, 0x7a, 0xd5), Color.rgb(0x06, 0x7a, 0xd5)};
            float[] pos = {0f, 0.08f, 0.16f, 0.25f, 0.33f, 0.41f, 0.5f, 0.58f, 0.66f, 1f};
            barShaderCache = new android.graphics.LinearGradient(0, y, 0, y + h, cols, pos, android.graphics.Shader.TileMode.CLAMP);
            barShaderY = y;
        }
        return barShaderCache;
    }

    private Bitmap iconFor(String name) {
        switch (TrackScanner.format(name)) {
            case TrackScanner.MIDI: return icMid;
            case TrackScanner.MMF: return icMmf;
            case TrackScanner.WAV: return icWav;
            case TrackScanner.AMR: return icAmr;
        }
        return icUnk;
    }

    private static String time(long ms) {
        long s = ms / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

                                                                            
    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(Color.BLACK);
        c.save();
        c.translate(ox, oy);
        c.scale(scale, scale);

        c.save();
        c.clipRect(0, 0, W, H);                                               
        if (act.background == BG_CUSTOM && background() == customBg) bitmapCrop(c, customBg, 0, 0, W, H);
        else bitmap(c, background(), 0, 0, W, H);
        if (mode == PLAYER) drawPlayer(c);
        else if (mode == PLAYLIST) drawPlaylist(c);
        else if (mode == ABOUT || mode == PROPERTIES) drawAbout(c);
        else if (mode == VOLUME) drawVolume(c);
        else if (mode == SETTINGS) drawSettings(c);
        else drawFiles(c);
        drawSoftkeys(c);
        if (menuItems != null) drawMenu(c);
        Converter cv = act.converter;
        if (cv != null && cv.result != null) { flash(cv.result); messageUntil = System.currentTimeMillis() + 3000; cv.result = null; }
        if (cv != null && cv.running) {
            String st = cv.status;
            drawMessage(c, "Конвертирую в MP3\n" + (st != null ? st : "") + "\n(Назад — отмена)");
        } else if (message != null && System.currentTimeMillis() < messageUntil) drawMessage(c, message);
        if (fileScan != null) {
            if (fileScanAdding) drawMessage(c, "Добавление в плейлист\n"
                    + fileScanPrepared + " / " + fileScanTotal + "\nНазад — отмена");
            else drawMessage(c, "Поиск файлов…\nНайдено: "
                    + fileScanFound + "\nНазад — отмена");
        }
        if (deletePlaylistPending) drawMessage(c, "Удалить из\nплейлиста?");
        if (deleteFilesPending != null) drawMessage(c, "Удалить с диска?");
        if (deleteFolderPending != null) drawMessage(c, "Удалить файл?\n" + new File(deleteFolderPending).getName());
        c.restore();

        drawFourNav(c);
        c.restore();
    }

    private void drawHeader(Canvas c, Bitmap icon, String title) {
        float x = 2;
        if (icon != null) {
            float ih = 14, iw = ih * icon.getWidth() / icon.getHeight();
            if (icon == icMmc && icFolder != null) {
                float slot = 14f * icFolder.getWidth() / icFolder.getHeight();
                iw = MMC_HEADER_WIDTH;
                ih = iw * icon.getHeight() / icon.getWidth();
                bitmap(c, icon, x + (slot - iw) / 2, 1.5f + (14 - ih) / 2, iw, ih);
                x += slot + 2;
            } else {
                bitmap(c, icon, x, 1.5f, iw, ih);
                x += iw + 2;
            }
        }

        if (searchActive && (mode == FILES || mode == PLAYLIST)) {
            drawSearchMagnifier(c);
            return;                                                  
        }
                                                                                                            
                                                                                                              
        float avail = (mode == FILES || mode == PLAYLIST ? W-19 : W) - x - 2;
        p.setTypeface(font);
        try { p.setLetterSpacing(0.03f); } catch (Throwable e) { }
        p.setTextSize(9.5f);
        float tw = p.measureText(title);
        if (tw <= avail) {
            text(c, title, x, 12.5f, 9.5f, fg(), true, Paint.Align.LEFT, avail);
            if (mode == FILES || mode == PLAYLIST) drawSearchMagnifier(c);
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (!title.equals(marqueeTitle)) { marqueeTitle = title; marqueeT0 = now; }
        int steps = (int) Math.ceil((tw - avail) / 2f);                                            
        long k = (now - marqueeT0) / 200;
        long ph = k % (2L * steps);
        float off = 2f * (ph <= steps ? ph : 2 * steps - ph);
        c.save();
        c.clipRect(x, 0, x+avail, LIST_TOP);
        text(c, title, x - off, 12.5f, 9.5f, fg(), true, Paint.Align.LEFT, 0);
        c.restore();
        postInvalidateDelayed(200 - (now - marqueeT0) % 200);
        if (mode == FILES || mode == PLAYLIST) drawSearchMagnifier(c);
    }

    private static final float FILE_CHECK_LEFT = W - 17f;
    private static final float FILE_CHECK_SIZE = 8f;

                                                                                    
    private void drawSearchMagnifier(Canvas c) {
                                                                                     
        final float iconCenter = (123.8f - 3.5f + 130.4f) * 0.5f;
        final float columnCenter = FILE_CHECK_LEFT + FILE_CHECK_SIZE * 0.5f;
        c.save();
        c.translate(columnCenter - iconCenter, 0f);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.05f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(Color.WHITE);
        c.drawCircle(123.8f, 6.3f, 3.5f, p);
        c.drawLine(126.2f, 8.9f, 130.4f, 13.1f, p);
        p.setStrokeWidth(0.65f);
        p.setColor(Color.argb(205,255,255,255));
        c.drawArc(new RectF(121.0f,3.5f,126.6f,9.1f),
                207f, 36f, false, p);                                                 
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    float searchTitleStart() {
        if (mode == FILES) {
            Bitmap icon = isRemovableRoot(dir) ? icMmc : icFolderHeader;
            if (icon != null) {
                float width = icon == icMmc && icFolder != null
                        ? 14f * icFolder.getWidth() / icFolder.getHeight()
                        : 14f * icon.getWidth() / icon.getHeight();
                return 2 + width + 2;
            }
        }
        return 2;
    }

    void searchOpened() {
        searchActive = true;
        searchText = "";
        searchLastFound = selected;
        layoutScreen(getWidth(), getHeight());
    }

    void searchChanged(String value) {
        if (!searchActive) return;
        searchText = value == null ? "" : value;
        if (searchText.isEmpty()) {
                                                                               
            if (searchLastFound >= 0 && searchLastFound < rowCount()) {
                selected = searchLastFound;
                revealSearchSelection();
            }
            invalidate();
            return;
        }
        String[] names = new String[rowCount()];
        if (mode == FILES) {
            for (int i=0; i<names.length; i++) names[i] = entries[i].getName();
        } else if (mode == PLAYLIST) {
            for (int i=0; i<names.length; i++)
                names[i] = MainActivity.displayName(act.playlist.get(i));
        } else return;
        int found = NameJumpSearch.first(names, searchText);
        if (found >= 0) {
            selected = found;
            searchLastFound = found;
            revealSearchSelection();
        } else selected = -1;
        invalidate();
    }

    private void revealSearchSelection() {
        if (selected < 0) return;
        float top = 0;
        for (int i=0; i<selected; i++) top += rowHeight(i);
        float visible = SOFT_Y - LIST_TOP;
                                                                                  
        scrollY = Math.max(0, top - visible * .24f);
        clampScroll();
    }

    void searchClosed() {
        searchActive = false;
        searchText = "";
        if (selected < 0 && searchLastFound >= 0 && searchLastFound < rowCount()) {
            selected = searchLastFound;
            revealSearchSelection();
        }
        searchLastFound = -1;
        layoutScreen(getWidth(), getHeight());
    }

    private String marqueeTitle = null;
    private long marqueeT0 = 0;

    private void openVolume() {
        volumeReturnMode = mode;
        mode = VOLUME;
        requestFocus();
        invalidate();
    }

    private void closeVolume() { mode = volumeReturnMode; invalidate(); }
    private void changeVolume(int delta) { act.setHeadsetVolume(act.headsetVolume + delta); invalidate(); }

                                                                                            
    private void drawVolume(Canvas c) {
        text(c, "Громкость", W/2, 13, 11, fg(), true, Paint.Align.CENTER, W-4);
        p.setShader(new android.graphics.LinearGradient(20,0,119,0,
                Color.rgb(0,128,147), Color.rgb(185,235,240), android.graphics.Shader.TileMode.CLAMP));
        for (int i=0;i<=4;i++) c.drawRect(20,volumeTicks[i]-.45f,119,volumeTicks[i]+.45f,p);
        p.setShader(null);
        int digitColor = whiteSkin() ? Color.rgb(0,77,87) : Color.rgb(174,235,240);
        for (int i=0;i<=4;i++) text(c,Integer.toString(i),17.5f,volumeTicks[i]+2.5f,9,digitColor,true,Paint.Align.RIGHT,10);
        c.save();
        c.clipRect(44.5f, volumeTicks[act.headsetVolume], 94.5f, 112);
        bitmap(c,volumeBell,44.5f,62,50,50);
        c.restore();
    }

    @Override public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (mode == VOLUME) {
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) { changeVolume(1); return true; }
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) { changeVolume(-1); return true; }
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER) { closeVolume(); return true; }
        }
        return super.onKeyDown(keyCode,event);
    }

    private void drawPlayer(Canvas c) {
        Playback pb = act.playback;
        boolean has = pb.path != null && pb.active;
        String cn = act.currentName();
        String nm = has ? pb.name : (cn != null ? cn : "Плейлист пуст");
        drawHeader(c, icPlayer, nm);                                                                    

                                                                                       
                                                                                          
        final boolean sampled = PlayerLayout.showProgress(has, pb.wav, cn,
                act.usesYamahaMidi()) || (has ? pb.hasReferenceDuration() : cn!=null&&TrackScanner.format(cn)==TrackScanner.MIDI);
        java.util.List<String> selectedQueue=act.queue();
        int selectedIndex=act.queuePos();
        String selectedPath=selectedIndex>=0&&selectedIndex<selectedQueue.size()?selectedQueue.get(selectedIndex):null;
        SampledProgress pending = pb.pendingMidiProgress();
        SampledProgress progress = pending != null ? pending
                : has && sampled ? pb.sampledProgress() : SampledProgress.EMPTY;
        if (midiScrubToken != null && midiScrubToken == pb.midiSeekToken())
            progress = SampledProgress.midiClock(midiScrubTarget, 0, (int)pb.mediaLengthMs());
                                                                                     
                                                                                              
        boolean waitingMa5 = has && sampled && !progress.hasDisplayDuration()
                && PlayerLayout.isYamahaName(pb.name) && !pb.usesMa7MmfSoundClock();
        if (sampled && !waitingMa5 && !progress.hasDisplayDuration())
            progress = pb.stoppedProgressFor(selectedPath);
        int playerReelFrame = pb.usesMa7MmfSoundClock()
                ? (int)((pb.ma7MmfReelElapsedMs() / REEL_FRAME_MS) % 4) : reelFrame;
        bitmap(c, reel[playerReelFrame], (W - 101) / 2, PlayerLayout.reelY(sampled), 101, 36);

        if (pb.error != null) {
                                                                 
            p.setTypeface(fontPlain); p.setTextSize(6f);
            List<String> lines = new ArrayList<String>();
            for (String part : pb.error.split("\n")) {
                String rest = part;
                while (rest.length() > 0 && lines.size() < 12) {
                    int k = p.breakText(rest, true, W - 8, null);
                    if (k <= 0) break;
                    lines.add(rest.substring(0, k)); rest = rest.substring(k);
                }
            }
            for (int i = 0; i < lines.size(); i++)
                text(c, lines.get(i), 4, 88 + i * 6.5f, 6f, fg(), false, Paint.Align.LEFT, 0);
        } else if (sampled) {
                                                                                                             
                                                                                                    
            float bx = MidiTimeline.BAR_X, by = MidiTimeline.BAR_Y;
            float bw = MidiTimeline.BAR_W, bh = MidiTimeline.BAR_H;                                               
            float f = progress.fraction;
            p.setColor(Color.rgb(0x00, 0x78, 0xb0));
            c.drawRect(bx + 1, by + 1, bx + bw + 1, by + bh + 1, p);
            p.setColor(Color.rgb(0x30, 0xbc, 0xec));
            c.drawRect(bx, by, bx + bw, by + bh, p);
            float ix = bx + 1, iy = by + 1, iw = bw - 2, ih = bh - 2;
            p.setColor(Color.rgb(0xbb, 0xe5, 0xfd));
            c.drawRect(ix, iy, ix + iw, iy + ih, p);
            if (f > 0) {
                p.setColor(Color.rgb(0x00, 0x19, 0x81));
                c.drawRect(ix, iy, ix + iw * f, iy + ih, p);
            }
            String timer = waitingMa5 ? PlayerLayout.time(progress.elapsedMs) + " / --:--"
                    : progress.displayTime();
            text(c, timer, W / 2, 137, 15, fg(), true, Paint.Align.CENTER, 0);
            if (has && !pb.preparing) {
                String midiRepair = pb.midiRepairNotice(), mmfRepair = pb.mmfNotice;
                String bottom = RepairNoticeLines.bottom(midiRepair, mmfRepair);
                String above = RepairNoticeLines.above(midiRepair, mmfRepair);
                float width = midiRepair!=null ? 34 : 30;
                if (bottom!=null)
                    text(c, bottom, 4, SOFT_Y - 6, 8, 0xffff4242, true, Paint.Align.LEFT, width);
                if (above!=null)
                    text(c, above, 4, SOFT_Y - 15, 8, 0xffff4242, true, Paint.Align.LEFT, width);
            }
        } else {
            long el = has ? pb.elapsedMs() : 0;
            text(c, time(el), W / 2, 128, 15, fg(), true, Paint.Align.CENTER, 0);
        }
    }

                                                                               
    private int rowCount() {
        if (mode == ABOUT || mode == PROPERTIES) return about.size();
        return mode == PLAYLIST ? act.playlist.size() : entries.length;
    }

    private float rowHeight(int i) {
        if (mode == ABOUT || mode == PROPERTIES) return about.get(i).h;
        if (mode == FILES && i < shortcutCount) return 15;
        if (mode == FILES && pickImage) return isDirectoryCached(entries[i]) ? 15 : 31;
        if (mode == FILES && i == selected && !isDirectoryCached(entries[i])) return 36;
        return 15;
    }

    private float listHeight() {
        float h = 0;
        for (int i = 0; i < rowCount(); i++) h += rowHeight(i);
        return h;
    }

    private void clampScroll() {
        float max = Math.max(0, listHeight() - (SOFT_Y - LIST_TOP - 1));
        if (scrollY > max) scrollY = max;
        if (scrollY < 0) scrollY = 0;
    }

    private int rowAt(float y) {
        float yy = LIST_TOP - scrollY;
        for (int i = 0; i < rowCount(); i++) {
            float h = rowHeight(i);
            if (y >= yy && y < yy + h) return i;
            yy += h;
        }
        return -1;
    }

    private void drawSelection(Canvas c, float y, float h) {
        bitmap(c, select, 2, y, W - 8, h);
    }

    private void drawPlaylist(Canvas c) {
        drawHeader(c, null, "Плейлист (" + act.playlist.size() + ")");
        c.save();
        c.clipRect(0, LIST_TOP, W, SOFT_Y);
        float y = LIST_TOP - scrollY;
        int[] order = dragOrder();
                                                                                            
        final int playlistRow=PlaylistPlaybackSelection.highlightedRow(act.current,act.playlist.size());
        for (int i = 0; i < rowCount(); i++) {
            float h = rowHeight(i);
            if (order[i] < 0) { y += h; continue; }                                               
            if (y + h > LIST_TOP && y < SOFT_Y) {
                boolean sel = dragFrom < 0 && order[i] == playlistRow;
                if (sel) drawSelection(c, y, h);
                int col = sel ? Color.rgb(16, 32, 72) : fg();
                drawTrackRow(c, order[i], y, col);
            }
            y += h;
        }
        if (dragFrom >= 0) {
                                                   
            float fy = dragY - dragGrab;
            drawSelection(c, fy, 15);
            drawTrackRow(c, dragFrom, fy, Color.rgb(16, 32, 72));
        }
        c.restore();
        drawScrollbar(c);
    }

    private void drawTrackRow(Canvas c, int t, float y, int col) {
        String item = act.playlist.get(t);
        String nm = MainActivity.displayName(item);
        bitmap(c, iconFor(nm), 5, y + 1, 11, 11);
        boolean cur = t == act.current;
        text(c, nm, 21, y + 11.5f, 10.5f, col, cur, Paint.Align.LEFT, W - 50);
        drawCheck(c, FILE_CHECK_LEFT, y, plMarked.contains(item), col);
    }

                                                                                                          
    private void drawCheck(Canvas c, float x, float y, boolean on, int col) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(col);
        c.drawRect(x, y + 3.5f, x + FILE_CHECK_SIZE, y + 11.5f, p);
        if (on) {
            p.setStrokeWidth(1.6f);
            Path ck = new Path();
            ck.moveTo(x + 1, y + 7.5f); ck.lineTo(x + 3.5f, y + 10); ck.lineTo(x + 9.5f, y + 2.5f);
            c.drawPath(ck, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

                                                                                 
    final java.util.Set<String> plMarked = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<String, Boolean>());

                                                                             
    int dragFrom = -1, dragTo = -1;
    float dragY, dragGrab;

                                                                                    
    private int[] dragOrder() {
        int n = act.playlist.size();
        int[] o = new int[n];
        if (dragFrom < 0) { for (int i = 0; i < n; i++) o[i] = i; return o; }
        int k = 0;
        for (int j = 0; j < n; j++) {
            if (j == dragTo) { o[j] = -1; continue; }
            if (k == dragFrom) k++;
            o[j] = k++;
        }
        return o;
    }

    private void updateDragTo() {
        int n = act.playlist.size();
        float top = LIST_TOP - scrollY;
        int slot = (int) Math.floor((dragY - dragGrab + 7.5f - top) / 15);
        dragTo = Math.max(0, Math.min(n - 1, slot));
    }

    private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd.MM.yy HH:mm", Locale.ROOT);

    private static String size(long n) {
        if (n < 1024) return n + " Bytes";
        return String.format(Locale.ROOT, "%.2f KB", n / 1024.0);
    }

    private void drawFiles(Canvas c) {
        String title = dir == null ? "Память телефона" : (roots.contains(dir) ? storageName(dir) : dir.getName());
        if (!marked.isEmpty()) title = "Отмечено: " + marked.size();
        if (pickImage) title = "Фон: " + title;
        if (folderLoading) title = "Загрузка...";
        drawHeader(c, isRemovableRoot(dir) ? icMmc : icFolderHeader, title);
        if (folderLoading && hideListWhileLoading) return;                                      
        if (!storageOk) {
            drawMessage(c, "Нужен доступ к файлам.\nНажми сюда, чтобы разрешить.");
            return;
        }
        c.save();
        c.clipRect(0, LIST_TOP, W, SOFT_Y);
        float y = LIST_TOP - scrollY;
        for (int i = 0; i < entries.length; i++) {
            float h = rowHeight(i);
            if (y + h > LIST_TOP && y < SOFT_Y) {
                File f = entries[i];
                boolean sel = i == selected;
                if (sel) drawSelection(c, y, h);
                int col = sel ? Color.rgb(16, 32, 72) : fg();
                if (i < shortcutCount) {
                    Bitmap icon = isRemovableRoot(f) ? icMmc : icFolder;
                    if (icon == icMmc && icMmc != null) {
                                                                                                 
                        float iw = MMC_ROW_WIDTH, ih = iw * icMmc.getHeight() / icMmc.getWidth();
                        bitmap(c, icMmc, 3 + (16 - iw) / 2, y + (15 - ih) / 2, iw, ih);
                    } else bitmap(c, icFolder, 3, y + 1.5f, 16, 11.7f);
                    text(c, storageName(f), 21, y + 11.5f, 10.5f, col, sel, Paint.Align.LEFT, W - 27);
                    y += h;
                    continue;
                }
                if (pickImage) {
                    if (isDirectoryCached(f)) {
                        bitmap(c, icFolder, 3, y + 1.5f, 16, 11.7f);
                        text(c, f.getName(), 21, y + 11.5f, 10.5f, col, sel, Paint.Align.LEFT, W - 27);
                    } else {
                        Bitmap t = thumb(f.getAbsolutePath());
                        if (t != null) bitmapCrop(c, t, 4, y + 2, 20, 27);
                        else { p.setColor(Color.argb(70, 255, 255, 255)); c.drawRect(4, y + 2, 24, y + 29, p); }
                        text(c, f.getName(), 29, y + 18.5f, 10.5f, col, sel, Paint.Align.LEFT, W - 35);
                    }
                    y += h;
                    continue;
                }
                if (isDirectoryCached(f)) bitmap(c, icFolder, 3, y + 1.5f, 16, 11.7f);
                else bitmap(c, iconFor(f.getName()), 5, y + 1, 11, 11);
                boolean box = checkable(f);
                text(c, f.getName(), 21, y + 11.5f, 10.5f, col, sel, Paint.Align.LEFT, box ? W - 42 : W - 27);
                if (box) drawCheck(c, FILE_CHECK_LEFT, y, marked.contains(f.getAbsolutePath()), col);
                if (sel && !isDirectoryCached(f)) {
                    text(c, size(f.length()), 21, y + 22.5f, 9.5f, col, false, Paint.Align.LEFT, W - 27);
                    text(c, dateFmt.format(new Date(f.lastModified())), 21, y + 32.5f, 9.5f, col, false, Paint.Align.LEFT, W - 27);
                }
            }
            y += h;
        }
        if (entries.length == 0 && !folderLoading) text(c, "Пусто", W / 2, 60, 10.5f, fg(), true, Paint.Align.CENTER, 0);
        c.restore();
        drawScrollbar(c);
    }

    private void drawScrollbar(Canvas c) {
        float total = listHeight(), view = SOFT_Y - LIST_TOP;
        if (total <= view) return;
        float th = Math.max(10, view * view / total);
        float ty = LIST_TOP + (view - th) * (scrollY / (total - view));
        p.setColor(fg());
        p.setAlpha(140);
        c.drawRoundRect(new RectF(W - 3.5f, ty, W - 1.5f, ty + th), 1, 1, p);
        p.setAlpha(255);
    }

    private boolean hasFileSelection() {
        return mode == FILES && !pickImage && !marked.isEmpty();
    }

    private void drawSoftCheck(Canvas c,float cx,float cy) {
        p.setColor(fg());
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        Path t = new Path();
        t.moveTo(cx - 5, cy); t.lineTo(cx - 1.5f, cy + 3.5f); t.lineTo(cx + 5, cy - 4);
        c.drawPath(t, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawSoftkeys(Canvas c) {
        String l, r;
        int center;                                    
        Playback pb = act.playback;
        int playGlyph = pb.active && !pb.paused ? 1 : 2;
        if (deleteFilesPending != null) { l = "Да"; r = "Нет"; center = 0; }
        else if (deleteFolderPending != null) { l = "Да"; r = "Нет"; center = 0; }
        else if (deletePlaylistPending) { l = "Да"; r = "Нет"; center = 0; }
        else if (menuItems != null) { l = mode == PLAYLIST && !plMarked.isEmpty() ? "Удалить" : ""; r = "Назад"; center = 0; }
        else if (mode == PLAYER) { l = act.folderMode ? "Назад" : "Плейлист"; r = "Опции"; center = playGlyph; }
        else if (mode == PLAYLIST) { l = plMarked.isEmpty() ? "Закрыть" : "Удалить"; r = act.playlist.isEmpty() ? "" : allPlaylistTracksMarked() ? "Снять" : "Выделить"; center = 0; }
        else if (mode == ABOUT || mode == PROPERTIES || mode == SETTINGS) { l = "Назад"; r = ""; center = 0; }
        else if (mode == VOLUME) { l = ""; r = "OK"; center = 3; }
        else if (fileScan != null) { l = "Назад"; r = ""; center = 0; }
        else if (hasFileSelection()) { l = "Отмена"; r = "Опции"; center = 3; }
        else { l = "Назад"; r = "Закрыть"; center = pickImage ? 0 : 3; }
        float base = 172;
        text(c, l, 3, base, 10.5f, fg(), true, Paint.Align.LEFT, 54);
        text(c, r, W - 3, base, 10.5f, fg(), true, Paint.Align.RIGHT, 54);
        p.setColor(fg());
        float cx = W / 2, cy = 167;
        if (center == 1) {
            c.drawRect(cx - 3.5f, cy - 4.5f, cx - 1.5f, cy + 4.5f, p);
            c.drawRect(cx + 1.5f, cy - 4.5f, cx + 3.5f, cy + 4.5f, p);
        } else if (center == 2) {
            Path t = new Path();
            t.moveTo(cx - 3, cy - 5); t.lineTo(cx - 3, cy + 5); t.lineTo(cx + 4.5f, cy); t.close();
            c.drawPath(t, p);
        } else if (center == 3) drawSoftCheck(c, cx, cy);
    }

                                                                         
    private RectF menuBox() {
        float ih = 15, h = menuItems.length * ih + 4, w = 112;
        return new RectF(W - w - 3, SOFT_Y - h - 1, W - 3, SOFT_Y - 1);
    }

    private void drawMenu(Canvas c) {
        RectF b = menuBox();
        p.setColor(Color.argb(255, 250, 252, 255));
        c.drawRoundRect(b, 2, 2, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(Color.rgb(40, 60, 110));
        c.drawRoundRect(b, 2, 2, p);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < menuItems.length; i++) {
            float y = b.top + 2 + i * 15;
            int col = Color.rgb(16, 32, 72);
            if (i == menuPressed) {
                bitmap(c, bar, b.left + 1, y, b.width() - 2, 15);
                col = Color.WHITE;
            }
            String s = menuItems[i];
            if (i == menuChecked) s = "• " + s;
            boolean box = menuChecks != null && i < menuChecks.length && menuChecks[i];
            boolean boxOn = box && menuOn != null && menuOn[i];
            float maxTextWidth = b.width() - (box ? 20 : 8);
            float labelSize = 10.5f;
            if ((mode == PLAYLIST || mode == FILES) && (s.equals("Снять выделение") || s.equals("Выделить всё") || s.equals("Выбрать всё"))) {
                p.setTypeface(font);
                try { p.setLetterSpacing(0.03f); } catch (Throwable ignored) { }
                p.setTextSize(labelSize);
                float measured = p.measureText(s);
                if (measured > maxTextWidth - 1) labelSize *= (maxTextWidth - 1) / measured;
            }
            text(c, s, b.left + 5, y + 11.2f, labelSize, col, true, Paint.Align.LEFT, maxTextWidth);
            if (box) drawCheck(c, b.right - 13, y, boxOn, col);
        }
    }

    private int menuPressed = -1;

    private void drawMessage(Canvas c, String msg) {
        String[] lines = msg.split("\n");
        float h = lines.length * 13 + 10;
        RectF b = new RectF(8, 70 - h / 2, W - 8, 70 + h / 2);
        p.setColor(Color.rgb(36, 150, 210));
        c.drawRoundRect(b, 4, 4, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(Color.WHITE);
        c.drawRoundRect(b, 4, 4, p);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < lines.length; i++)
            text(c, lines[i], W / 2, b.top + 15 + i * 13, 10.5f, Color.WHITE, true, Paint.Align.CENTER, W - 20);
    }

    private Bitmap[] fourNavBase = new Bitmap[4];
    private Bitmap[] fourNavGlyph = new Bitmap[7];
    private final Bitmap[] approvedFooterGlyph = new Bitmap[4];
    private Bitmap footerBarLeft,footerBarRight;
    private void drawFourNav(Canvas c) {
        int theme=2;                            
        if(fourNavBase[theme]==null)fourNavBase[theme]=load("ui/panel176_"+theme+".png");
        c.save(); c.translate(0,H);
        c.clipRect(0,0,W,NAV);
        p.setColor(0xff092842); c.drawRect(0,0,W,NAV,p);
        final float panelH=28.5f, top=(NAV-panelH)/2f;
        final boolean play=act.playback.footerShowsPlay();
        bitmap(c,fourNavBase[theme],1.2f,top,129.6f,panelH);
        for(int k=0;k<4;k++){
            int glyph=FooterArtwork.glyph(k,act.panelPlayMode(),play);
            Bitmap image;
            if(FooterArtwork.approved(glyph)){
                if(approvedFooterGlyph[glyph]==null)
                    approvedFooterGlyph[glyph]=load("ui/settings_footer_g"+glyph+".png");
                image=approvedFooterGlyph[glyph];
            }else{
                if(fourNavGlyph[glyph]==null)fourNavGlyph[glyph]=load("ui/panel176_g"+glyph+".png");
                image=fourNavGlyph[glyph];
            }
            float x=1.2f+k*32.4f;
            boolean pressed=navPressed==k;
            if(pressed){p.setColor(0x24001e36);c.drawRoundRect(new RectF(x+.5f,top+.9f,x+31.9f,top+panelH-.9f),.8f,.8f,p);}
            float px=pressed?.154f:0, py=pressed?.22f:0;
            if(FooterArtwork.sideBar(k)){
                if(footerBarLeft==null)footerBarLeft=load("ui/settings_footer_bar_left.png");
                if(footerBarRight==null)footerBarRight=load("ui/settings_footer_bar_right.png");
                if(k==0)bitmap(c,footerBarLeft,10.69f+px,11.26f+py,4,10);
                else bitmap(c,footerBarRight,117.84f+px,11.26f+py,4,10);
            }
            if(k==1&&play) {
                bitmap(c,image,28.61f+px,4.67f+py,41.14f,22);
                continue;
            }
                                                                                 
            float gw=187f*.22f, gh=100f*.22f;
            if(glyph==1)gh*=62f/58f;                                          
                                                                                                 
            float faceX = glyph==0 ? .44f : glyph==2 ? -.44f : glyph==1 ? -.11f : 0f;
            float faceY = glyph==0 || glyph==2 ? -.22f : glyph==1 ? -1.5f*gh/100f : 0f;
            bitmap(c,image,x+(32.4f-gw)/2f+faceX+px,top+(panelH-gh)/2f+faceY+py,gw,gh);
        }
        c.restore();
    }
    void refreshFooter() { postInvalidate(); }
    private int fourNavKey(float x) {
        return SettingsSelectorHit.footerKey(mode==SETTINGS,x,W);
    }
    private int navPressed = -1;

                                                                             
    private float downX, downY, lastY;
    private boolean dragging;
    private VelocityTracker vt;
    private float flingV = 0;                                                                    
    private long flingT = 0;
    private boolean stoppedFling;                                               

    private boolean listMode() { return mode == PLAYLIST || mode == FILES || mode == ABOUT || mode == PROPERTIES; }

    private final Runnable animator = new Runnable() {
        public void run() {
            long now = System.nanoTime();
            float dt = Math.min(0.05f, (now - flingT) / 1e9f);
            flingT = now;
            boolean again = false;
            if (dragFrom >= 0) {
                                                                                
                float edge = 0;
                if (dragY < LIST_TOP + 12) edge = -90;
                else if (dragY > SOFT_Y - 12) edge = 90;
                if (edge != 0) { scrollY += edge * dt; clampScroll(); updateDragTo(); }
                again = true;
            } else if (Math.abs(flingV) > 8) {
                float before = scrollY;
                scrollY += flingV * dt;
                clampScroll();
                flingV *= (float) Math.exp(-2.8 * dt);                                          
                if (scrollY == before) flingV = 0;
                again = flingV != 0;
            } else flingV = 0;
            invalidate();
            if (again) postOnAnimation(this);
        }
    };

    private void startAnim() {
        flingT = System.nanoTime();
        removeCallbacks(animator);
        postOnAnimation(animator);
    }

    private final InitialTouch initialTouch = new InitialTouch(W, H + NAV, LIST_TOP, SOFT_Y);
    private int pressedMode;
    private Runnable[] pressedMenu;
    private Object pressedOverlay;
    private Object midiScrubToken;
    private long midiScrubTarget;

    private Object currentOverlay() {
        if (fileScan != null) return fileScan;
        if (deleteFilesPending != null) return deleteFilesPending;
        if (deleteFolderPending != null) return deleteFolderPending;
        if (deletePlaylistPending) return Boolean.TRUE;
        return null;
    }

    private boolean sameTouchScreen() {
        return mode == pressedMode && menuActions == pressedMenu && currentOverlay() == pressedOverlay;
    }

    private void resetFolderGesture() {
        initialTouch.cancel();
        midiScrubToken = null;
        navPressed = -1; menuPressed = -1; dragFrom = -1;
        downX = -1; downY = -1; dragging = false; stoppedFling = false;
        flingV = 0;
        if (vt != null) { vt.recycle(); vt = null; }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (folderTouch.consume(e.getActionMasked(), folderLoading && mode == FILES)) {
            resetFolderGesture();
            invalidate();
            return true;
        }
        float x = (e.getX() - ox) / scale, y = (e.getY() - oy) / scale;
        final int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            resetFolderGesture();
            invalidate();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN && mode == PLAYER && menuItems == null
                && currentOverlay() == null && MidiTimeline.hit(x, y)) {
            Playback pb = act.playback;
            midiScrubToken = pb.midiSeekToken();
            if (midiScrubToken != null) {
                midiScrubTarget = MidiTimeline.target(x, pb.mediaLengthMs());
                invalidate();
                return true;
            }
        }
        if (midiScrubToken != null) {
            Playback pb = act.playback;
            final boolean valid = mode == PLAYER && menuItems == null && currentOverlay() == null
                    && midiScrubToken == pb.midiSeekToken();
            if (!valid || action == MotionEvent.ACTION_UP) {
                Object token = midiScrubToken;
                midiScrubToken = null;
                if (valid && pb.seekMidiFromBar(token, MidiTimeline.target(x, pb.mediaLengthMs())))
                    act.updateService();
            } else if (action == MotionEvent.ACTION_MOVE) {
                midiScrubTarget = MidiTimeline.target(x, pb.mediaLengthMs());
            }
            invalidate();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            pressedMode = mode;
            pressedMenu = menuActions;
            pressedOverlay = currentOverlay();
            initialTouch.begin(x, y, menuItems == null && listMode() && pressedOverlay == null);
        } else if (!initialTouch.active() || !sameTouchScreen()) {
            resetFolderGesture();
            invalidate();
            return true;
        }
        if (pressedOverlay != null) {
            if (action == MotionEvent.ACTION_UP) {
                final InitialTouch.Point start = initialTouch.finish(x,y);
                if (start != null) {
                    if (fileScan != null) {
                        if (start.x >= 0 && start.x < 52 && start.y >= SOFT_Y && start.y <= H)
                            cancelFileScan();
                    } else {
                                                                                                        
                        int key = deletePlaylistKey(x, y);
                        if (key != 0 && key == deletePlaylistKey(start.x, start.y)) {
                            if (deleteFilesPending != null) finishDeleteFiles(key == 1);
                            else if (deleteFolderPending != null) finishDeleteFolder(key == 1);
                            else if (deletePlaylistPending) finishDeletePlaylist(key == 1);
                        }
                    }
                }
            }
            return true;
        }
        if (vt == null) vt = VelocityTracker.obtain();
        vt.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; lastY = y; dragging = false;
                stoppedFling = Math.abs(flingV) > 40;
                flingV = 0;
                if (y >= H && y < H + NAV && x >= 0 && x <= W && menuItems == null) navPressed = fourNavKey(x);
                if (menuItems != null) {
                    RectF b = menuBox();
                    menuPressed = b.contains(x, y) ? (int) ((y - b.top - 2) / 15) : -1;
                    if (menuPressed >= menuItems.length) menuPressed = -1;
                } else if (mode == PLAYLIST && x < 20 && y > LIST_TOP && y < SOFT_Y) {
                    int i = rowAt(y);
                    if (i >= 0) {
                        float top = LIST_TOP - scrollY;
                        for (int k = 0; k < i; k++) top += rowHeight(k);
                        dragFrom = i; dragTo = dragFrom; dragY = y; dragGrab = y - top;
                        startAnim();
                    }
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragFrom >= 0) {
                    dragY = y;
                    if (Math.abs(y - downY) > 3) dragging = true;
                    updateDragTo();
                    invalidate();
                } else if (initialTouch.isListGesture()) {
                    if (dragging || Math.abs(y - downY) > 4) {
                        dragging = true;
                        scrollY -= y - lastY;
                        clampScroll();
                        invalidate();
                    }
                }
                lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
                final InitialTouch.Point target = initialTouch.finish(x, y);
                navPressed = -1;
                if (dragFrom >= 0) {
                    int from = dragFrom, to = dragTo;
                    dragFrom = -1;
                    if (dragging) {
                        if (to != from) { act.moveTrack(from, to); selected = to; }
                    } else if (target != null) tap(target.x, target.y);
                } else if (dragging) {
                    vt.computeCurrentVelocity(1000);
                    flingV = -vt.getYVelocity() / scale;
                    if (Math.abs(flingV) > 60) startAnim(); else flingV = 0;
                } else if (target != null && (!stoppedFling || !target.list)) tap(target.x, target.y);
                menuPressed = -1;
                vt.recycle(); vt = null;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

                             
    boolean onBack() {
        if (searchActive) { act.closeInlineSearch(); return true; }
        if (folderLoading && mode == FILES) {
            folderGeneration++;
            if (folderTask != null) folderTask.cancel(true);
            folderLoading = false;
            if (!hasFileSelection()) mode = PLAYER;
            invalidate(); return true;
        }
        if (fileScan != null) { cancelFileScan(); return true; }
        if (deleteFilesPending != null) { finishDeleteFiles(false); return true; }
        if (deleteFolderPending != null) { finishDeleteFolder(false); return true; }
        if (deletePlaylistPending) { finishDeletePlaylist(false); return true; }
        if (act.converter != null && act.converter.running) { act.converter.cancel = true; return true; }
        if (menuItems != null) { backMenu(); return true; }
        if (mode == VOLUME) { closeVolume(); return true; }
        if (mode == SETTINGS) { closeSettings(); return true; }
        if (mode == FILES) { softLeft(); return true; }
        if (mode == PROPERTIES) { closeProperties(); return true; }
        if (mode == ABOUT) { mode = PLAYER; scrollY = 0; invalidate(); return true; }
        if (mode == PLAYLIST && (!plMarked.isEmpty() || playlistBulkSelection)) { resetPlaylistSelection(); invalidate(); return true; }
        if (mode == PLAYLIST) { mode = PLAYER; invalidate(); return true; }
        if (mode == PLAYER && act.folderMode) { backToFolder(); return true; }
        return false;
    }

    private float lastTapX;

    private void tap(float x, float y) {
        if (act.converter != null && act.converter.running) return;
        if (y >= H && y < H + NAV && x >= 0 && x <= W) {
            if (menuItems == null) {
                int key=fourNavKey(x);
                if(key==0)act.prev();
                else if(key==1){
                    if(act.playback.footerShowsPlay())act.restartSelectedFromFooter();
                    else act.playback.stopKeepDurationAsync();
                }
                else if(key==2)act.cyclePanelPlayMode();
                else act.next(true);
            }
            return;
        }
        if (x < 0 || x > W || y < 0 || y > H) return;
        if (menuItems != null) {
            if (mode == PLAYLIST && !plMarked.isEmpty() && y >= SOFT_Y && x < 52) {
                closeMenu(); requestPlaylistDelete(); return;
            }
            RectF b = menuBox();
            if (b.contains(x, y)) {
                int i = (int) ((y - b.top - 2) / 15);
                if (i >= 0 && i < menuItems.length) {
                    Runnable r = menuActions[i];
                    closeMenu();
                    r.run();
                }
            } else backMenu();
            return;
        }
        if ((mode == FILES || mode == PLAYLIST) && y >= 0 && y < LIST_TOP && x >= 111) {
            if (searchActive) act.closeInlineSearch();
            else if (!folderLoading) act.openInlineSearch();
            return;
        }
        if (mode == SETTINGS) { tapSettings(x, y); return; }
        if (mode == VOLUME) {
            if (y >= SOFT_Y && x >= 52) closeVolume();
            else if (x >= 8 && x <= 124 && y >= 57 && y <= 117) {
                int best = 1;
                for (int i=2;i<=4;i++) if (Math.abs(y-volumeTicks[i]) < Math.abs(y-volumeTicks[best])) best=i;
                act.setHeadsetVolume(best); invalidate();
            }
            return;
        }
        if (y >= SOFT_Y) {
            if (x < 52) {
                if (hasFileSelection()) cancelFileSelection();
                else softLeft();
            }
            else if (x < 80) softCenter();
            else softRight();
            return;
        }
        lastTapX = x;
        if (mode == PLAYLIST) tapPlaylist(y);
        else if (mode == FILES) tapFiles(y);
    }

    private void cancelFileSelection() {
        if (searchActive) act.closeInlineSearch();
        flingV = 0;
        marked.clear();
        filesBulkSelection = false;
        invalidate();
    }

    private void softLeft() {
        if (searchActive) act.closeInlineSearch();
        flingV = 0;
        if (mode == PLAYER && act.folderMode) { backToFolder(); return; }
        if (mode == PLAYER) openPlaylist();
        else if (mode == PLAYLIST) {
            if (!plMarked.isEmpty()) { requestPlaylistDelete(); return; }
            mode = PLAYER; resetPlaylistSelection();
        }
        else if (mode == PROPERTIES) { closeProperties(); }
        else if (mode == ABOUT) { mode = PLAYER; scrollY = 0; }
        else {
            rememberFolderPosition();
            File child = dir;
            File parent = StorageRoots.parentDirectory(roots, dir);
            if (parent == null) {
                                                                                         
                if (hasFileSelection()) { invalidate(); return; }
                if (!pickImage) act.stopFolder();
                mode = PLAYER; marked.clear(); pickImage = false;
            } else openDir(parent, child.getAbsolutePath());
        }
        invalidate();
    }

    private void openPlaylist() {
        if (searchActive) act.closeInlineSearch();
        mode = PLAYLIST; selected = act.current; resetPlaylistSelection();
                                               
        scrollY = act.current >= 0 ? act.current * 15 + 7.5f - (SOFT_Y - LIST_TOP) / 2 : 0;
        clampScroll();
    }

                                                                                                    
    private void backToFolder() {
        File d = act.folderDir != null ? new File(act.folderDir) : null;
        String cur = act.folderCur >= 0 && act.folderCur < act.folder.size() ? act.folder.get(act.folderCur) : null;
        act.stopFolder();                                                   
        if (d == null || !d.isDirectory()) { openFiles(); return; }
        mode = FILES;
        pickImage = false;
        marked.clear();
        openDir(d, cur, true);
        invalidate();
    }

    private void softCenter() {
        if (mode == FILES) { if (!pickImage && fileScan == null) addFiles(); return; }
        if (mode != PLAYER) return;
        Playback pb = act.playback;
        if (pb.active) pb.togglePause();
        else act.playCurrent();
        invalidate();
    }

    private void softRight() {
        if (searchActive) act.closeInlineSearch();
        if (mode == FILES) {
            if (!pickImage && !marked.isEmpty()) { openFileOptions(); return; }
            rememberFolderPosition();
            if (!pickImage) act.stopFolder();
            mode = PLAYER; marked.clear(); pickImage = false; invalidate(); return;
        }
        if (mode == ABOUT || mode == PROPERTIES) return;
        if (mode == PLAYLIST) {
            if (!act.playlist.isEmpty()) {
                if (allPlaylistTracksMarked()) { resetPlaylistSelection(); invalidate(); }
                else selectAllPlaylistTracks();
            }
            return;
        }
        List<String> items = new ArrayList<String>();
        List<Runnable> acts = new ArrayList<Runnable>();
        if (act.folderMode && mode == PLAYER) {
                                                      
            items.add("Добавить в плейлист");
            acts.add(new Runnable() { public void run() {
                String s = act.addFolderTrack();
                if (s == null) flash("Нечего\nдобавлять");
                else invalidate();
            } });
        } else {
            items.add("Проводник");
            acts.add(new Runnable() { public void run() { openFiles(); } });
        }
        items.add("Задать фон");
        acts.add(new Runnable() { public void run() { openBgMenu(); } });
        if (act.folderMode && mode == PLAYER) {
            final String target = act.folderCur >= 0 && act.folderCur < act.folder.size()
                    ? act.folder.get(act.folderCur) : null;
            items.add("Удалить");
            acts.add(new Runnable() { public void run() { requestDeleteFolder(target); } });
        }
        items.add("Экспорт в MP3");
        acts.add(new Runnable() { public void run() { convertMp3(); } });
        items.add("Настройки");
        acts.add(new Runnable() { public void run() { openSettings(); } });
        items.add("Свойства");
        acts.add(new Runnable() { public void run() { openProperties(); } });
        items.add("О приложении");
        acts.add(new Runnable() { public void run() { openAbout(); } });
        openMenu(items.toArray(new String[0]), acts.toArray(new Runnable[0]), -1);

    }

    private void openFileOptions() {
        if (marked.isEmpty()) return;
        final boolean all = filesBulkSelection || allVisibleFilesMarked();
        List<String> items = new ArrayList<String>();
        List<Runnable> actions = new ArrayList<Runnable>();
        items.add(all ? "Снять выделение" : "Выбрать всё");
        actions.add(new Runnable() { public void run() {
            if (all) { marked.clear(); filesBulkSelection = false; }
            else { filesBulkSelection = true; for (int i = shortcutCount; i < entries.length; i++) {
                File f = entries[i];
                if (checkable(f)) marked.add(f.getAbsolutePath());
            } }
            if (!marked.isEmpty()) openFileOptions();
            invalidate();
        } });
        items.add("Добавить в плейлист");
        actions.add(new Runnable() { public void run() { addFiles(); } });
        items.add("Удалить");
        actions.add(new Runnable() { public void run() {
            deleteFilesPending = new ArrayList<String>(marked);
            invalidate();
        } });
        openMenu(items.toArray(new String[0]), actions.toArray(new Runnable[0]), -1);
    }

    private boolean allVisibleFilesMarked() {
        int count = 0;
        for (int i = shortcutCount; i < entries.length; i++) {
            File f = entries[i];
            if (!checkable(f)) continue;
            count++;
            if (!marked.contains(f.getAbsolutePath())) return false;
        }
        return count > 0;
    }

    private void finishDeleteFiles(boolean yes) {
        final List<String> targets = deleteFilesPending;
        deleteFilesPending = null;
        if (!yes || targets == null) { invalidate(); return; }
        final File currentDir = dir;
        new Thread(new Runnable() { public void run() {
            final int[] counts = act.deleteSelectedDiskPaths(targets);
            post(new Runnable() { public void run() {
                marked.clear(); filesBulkSelection = false;
                openDir(currentDir);
                flash(counts[1] == 0 ? "Удалено: " + counts[0]
                        : "Удалено: " + counts[0] + "\nОшибок: " + counts[1]);
            } });
        } }, "m65-file-delete").start();
    }

    private void resetPlaylistSelection() {
        plMarked.clear();
        playlistBulkSelection = false;
    }

    private boolean allPlaylistTracksMarked() {
        return !act.playlist.isEmpty() && plMarked.size() == act.playlist.size() && plMarked.containsAll(act.playlist);
    }

    private void selectAllPlaylistTracks() {
        if (!act.playlist.isEmpty()) {
            plMarked.addAll(act.playlist);
            playlistBulkSelection = true;
        }
        invalidate();
    }

    private void requestPlaylistDelete() {
        if (plMarked.isEmpty()) return;
        if (playlistBulkSelection || plMarked.size() == act.playlist.size()) {
            deletePlaylistPending = true;
            flingV = 0;
            invalidate();
        } else removeMarkedPlaylistTracks();
    }

                                                                           
    private int deletePlaylistKey(float x, float y) {
        if (y < SOFT_Y || y > H || x < 0 || x > W) return 0;
        if (x < 52) return 1;
        if (x >= 80) return 2;
        return 0;
    }

    private void finishDeletePlaylist(boolean yes) {
        if (!deletePlaylistPending) return;
        deletePlaylistPending = false;
        if (yes) removeMarkedPlaylistTracks();
        else invalidate();                                                          
    }

    private void requestDeleteFolder(String path) {
        if (path == null || !act.folderMode || !act.folder.contains(path)) return;
        deleteFolderPending = path;
        flingV = 0;
        invalidate();
    }

    private void finishDeleteFolder(boolean yes) {
        String path = deleteFolderPending;
        deleteFolderPending = null;
        if (path == null) return;
        if (!yes) { invalidate(); return; }
        File parent = new File(path).getParentFile();
        if (!act.deleteFolderFile(path)) {
            flash("Не удалось\nудалить файл");
            invalidate();
            return;
        }
        if (act.folderMode) {
            mode = PLAYER;
        } else {
            mode = FILES;
            pickImage = false;
            marked.clear();
            openDir(parent);
        }
        invalidate();
    }

    private void removeMarkedPlaylistTracks() {
        act.removeTracks(plMarked);
        resetPlaylistSelection();
        selected = -1;
        dragFrom = dragTo = -1;
        flingV = 0;
        clampScroll();
        invalidate();
    }

                                                                                       
    private void convertMp3() {
        List<String> t = new ArrayList<String>();
        if (mode == PLAYLIST && !plMarked.isEmpty()) {
            for (String s : act.playlist) if (plMarked.contains(s)) t.add(s);
            resetPlaylistSelection();
        } else if (mode == PLAYLIST && selected >= 0 && selected < act.playlist.size()) {
            t.add(act.playlist.get(selected));
        } else if (act.folderMode && act.folderCur >= 0 && act.folderCur < act.folder.size()) {
            t.add(act.folder.get(act.folderCur));
        } else if (act.current >= 0 && act.current < act.playlist.size()) {
            t.add(act.playlist.get(act.current));
        }
        if (t.isEmpty()) { flash("Нечего\nконвертировать"); return; }
        act.converter.start(t);
        invalidate();
    }

    private void openSettings() {
        settingsReturnMode = mode;
        mode = SETTINGS;
        flingV = 0;
        requestFocus();
        invalidate();
    }

    private void closeSettings() { mode = settingsReturnMode; invalidate(); }

                                                                          
    private static final float SETTINGS_FIRST_Y = 31f, SETTINGS_ROW_STEP = 17f;
    private static final float SETTINGS_MIDI_Y = SETTINGS_FIRST_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_MMF_Y = SETTINGS_MIDI_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_VIB_Y = SETTINGS_MMF_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_LIGHT_Y = SETTINGS_VIB_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_TORCH_Y = SETTINGS_LIGHT_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_VOLUME_Y = SETTINGS_TORCH_Y + SETTINGS_ROW_STEP;
    private static final float SETTINGS_HIT_HALF = 7f;
    private void drawSettings(Canvas c) {
        drawHeader(c, null, "Настройки");
        drawSettingSelector(c, SETTINGS_FIRST_Y, "Буфер", act.audioBufferMs+" мс");
        drawSettingSelector(c, SETTINGS_MIDI_Y, "MIDI", MidiEngineChoice.label(act.midiEngineChoice));
        drawSettingSelector(c, SETTINGS_MMF_Y, "MMF", act.mmfMa7 ? "Yamaha MA-7" : "Yamaha MA-5");
        drawEffectSelector(c, SETTINGS_VIB_Y, "Вибрация", act.smafVibration);
        drawEffectSelector(c, SETTINGS_LIGHT_Y, "Подсветка", act.smafBacklight);
        drawEffectSelector(c, SETTINGS_TORCH_Y, "Вспышка", act.smafFlashlight);
        text(c,"Громкость",8,SETTINGS_VOLUME_Y+3.4f,10.5f,fg(),false,Paint.Align.LEFT,W-16);
    }

    private void drawSettingSelector(Canvas c,float centerY,String label,String value) {
        text(c,label,8,centerY+3.4f,10.5f,fg(),false,Paint.Align.LEFT,30);
        float leftValue = 48;
        float rightValue = 115;
        p.setColor(Color.rgb(255,125,66)); c.drawRect(leftValue,centerY-5,rightValue,centerY+5,p);
        text(c,value,(leftValue+rightValue)/2,centerY+3.4f,9.5f,Color.BLACK,false,Paint.Align.CENTER,rightValue-leftValue-2);
        drawBufferArrow(c,leftValue-4.5f,centerY,false);
        drawBufferArrow(c,rightValue+4.5f,centerY,true);
    }

    private void drawEffectSelector(Canvas c,float y,String label,boolean enabled) {
        text(c,label,8,y+3.4f,10.5f,fg(),false,Paint.Align.LEFT,68);
        p.setColor(Color.rgb(255,125,66)); c.drawRect(82,y-5,115,y+5,p);
        text(c,enabled?"Вкл":"Выкл",98.5f,y+3.4f,9.5f,Color.BLACK,false,Paint.Align.CENTER,31);
        drawBufferArrow(c,77.5f,y,false); drawBufferArrow(c,119.5f,y,true);
    }

    private void drawBufferArrow(Canvas c,float x,float y,boolean right) {
        float d = right ? 1 : -1;
        Path a = new Path();
        a.moveTo(x-d*2.5f,y-4); a.lineTo(x+d*2.5f,y); a.lineTo(x-d*2.5f,y+4); a.close();
        p.setColor(Color.BLACK); c.drawPath(a,p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(.55f); p.setColor(Color.rgb(222,219,173));
        c.drawPath(a,p); p.setStyle(Paint.Style.FILL);
    }

    private void changeBuffer(int delta) {
        int index = Playback.normalizeBufferMs(act.audioBufferMs) / 250 - 1;
        int ms = (Math.floorMod(index + delta, 4) + 1) * 250;
        if (ms == act.audioBufferMs) return;
        act.setAudioBufferMs(ms);
        invalidate();
    }

    private void tapSettings(float x,float y) {
        if (y >= SOFT_Y) { if (x < 52) closeSettings(); return; }
        if (Math.abs(y - SETTINGS_VOLUME_Y) <= SETTINGS_HIT_HALF && x >= 6 && x <= 126) { openVolume(); return; }
        int row=SettingsSelectorHit.row(y, SETTINGS_FIRST_Y, SETTINGS_ROW_STEP);
        int delta=SettingsSelectorHit.direction(row,x);
        if(delta==0)return;
        switch(row) {
            case 0: changeBuffer(delta); return;
            case 1:
                if(act.converter != null && act.converter.running)return;
                act.changeMidiEngine(delta);
                break;
            case 2: act.setMmfMa7(!act.mmfMa7); break;
            case 3: act.toggleSmafVibration(); break;
            case 4: act.toggleSmafBacklight(); break;
            case 5: act.toggleSmafFlashlight(); break;
            default: return;
        }
        invalidate();
    }

    private void backMenu() {
        Runnable parent = menuBack;
        closeMenu();
        if (parent != null) parent.run();
    }

    private void openMenu(String[] items, Runnable[] acts, int checked) {
        menuBack = null;
        menuItems = items;
        menuActions = acts;
        menuChecked = checked;
        menuChecks = null;
        menuOn = null;
        invalidate();
    }

    private void closeMenu() {
        menuBack = null;
        menuItems = null;
        menuChecks = null;
        menuActions = null;
        invalidate();
    }

    private void openBgMenu() {
        Runnable[] acts = new Runnable[BG_NAMES.length];
        for (int i = 0; i < acts.length; i++) {
            final int k = BackgroundCatalog.idAt(i);
                                                                                 
            acts[i] = new Runnable() { public void run() { act.background = k; act.saveState(); openBgMenu(); } };
        }
        acts[BackgroundCatalog.menuIndex(BG_CUSTOM)] = new Runnable() {
            public void run() {
                marked.clear();
                mode = FILES;
                pickImage = true;
                File d = act.lastDir != null ? new File(act.lastDir) : null;
                openDir(d);
            }
        };
        openMenu(BG_NAMES, acts, BackgroundCatalog.menuIndex(act.background));
    }

    private void tapPlaylist(float y) {
        int i = rowAt(y);
        if (i < 0) return;
        if (i >= act.playlist.size()) return;
        if (lastTapX > W - 24) {
            String item = act.playlist.get(i);
            if (!plMarked.remove(item)) plMarked.add(item);
            if (plMarked.isEmpty()) playlistBulkSelection=false;
        } else {
            selected = i;
            act.playIndex(i);                             
        }
        act.saveState();
        invalidate();
    }

                                                                             
    static class Line {
        final String s; final float size, h; final boolean bold, image;
        Line(String s, float size, boolean bold, float h, boolean image) { this.s = s; this.size = size; this.bold = bold; this.h = h; this.image = image; }
    }
    final List<Line> about = new ArrayList<Line>();

                                                                                                   
    static final String[] FW_CREDITS = {
            "Media Player", "developed by", "Markus Kluck", "and", "Daniel Peters", "Jan 2003 - Mar 2004", "",
            "special thanks to:", "Reinhard P.", "Andreas G.", "Wolfgang F.", "Klaus E.", "and", "Thomas H. & Qiang Z."};

    private void addPara(String text, float size, boolean bold) {
        if (text.length() == 0) { about.add(new Line("", size, false, size * 0.7f, false)); return; }
        p.setTypeface(bold ? font : fontPlain);
        try { p.setLetterSpacing(0.03f); } catch (Throwable e) { }                                      
        p.setTextSize(size);
        String rest = text;
        while (rest.length() > 0) {
            int k = Math.max(1, p.breakText(rest, true, W - 14, null));
            if (k < rest.length()) {
                int sp = rest.lastIndexOf(' ', k);
                if (sp > 0) k = sp;
            }
            about.add(new Line(rest.substring(0, k).trim(), size, bold, size * 1.25f, false));
            rest = rest.substring(k).trim();
        }
    }

    private void openAbout() {
        about.clear();
        about.add(new Line("", 0, false, 46, true));
        addPara("S-Gold Media Player", 12, true);
        String version = act.installedVersionName();
                                                                                      
        String display = version.replaceFirst("^0\\.11\\.0-alpha\\.([0-9]+\\.[0-9]+\\.[0-9]+)$", "0.11.0 alpha $1");
        addPara("Версия " + display, 9, false);
        addPara("", 10, false);
        for (String l : FW_CREDITS) addPara(l, 10, l.equals("Media Player") || l.equals("special thanks to:"));
        addPara("", 10, false);
        addPara("Основано на проектах:", 9, true);
        addPara("QEMU-PMB887X (Azq2)", 9, false);
        addPara("Teakra (wwylele)", 9, false);
        addPara("ATS-MA2", 9, false);
        addPara("MCP-MA7", 9, false);
        addPara("Winlator (brunodev85)", 9, false);
        addPara("Wine (A. Julliard & Wine Team)", 9, false);
        addPara("Box64 (ptitSeb)", 9, false);
        addPara("Yamaha SMAF Player (akustikrausch)", 9, false);
        addPara("Tone.js MIDI (Yotam Mann)", 9, false);
        addPara("MIDI.py (Peter Billam)", 9, false);
        addPara("", 10, false);
        mode = ABOUT;
        selected = -1;
        scrollY = 0;
        invalidate();
    }

    private int propertiesGeneration;
    private String propertiesPath;
    private void closeProperties() {
        propertiesGeneration++;
        propertiesPath = null;
        mode = PLAYER;
        scrollY = 0;
        flingV = 0;
        invalidate();
    }

    private void openProperties() {
        mode = PROPERTIES;
        refreshTrackProperties(true);
    }

    void onTrackChanged() { refreshTrackProperties(false); }

    private void refreshTrackProperties(boolean force) {
        if (mode != PROPERTIES) return;
        List<String> q = act.queue();
        int i = act.queuePos();
        final String path = i >= 0 && i < q.size() ? q.get(i) : null;
        if (!force && java.util.Objects.equals(path, propertiesPath)) return;
        propertiesPath = path;
        int generation = ++propertiesGeneration;
        scrollY = 0; flingV = 0;
        showProperties(path, null);
        if (path == null) return;
        Thread t = new Thread(() -> {
            MainActivity.TrackProperties result = act.readTrackProperties(path);
            post(() -> {
                if (mode == PROPERTIES && propertiesGeneration == generation)
                    showProperties(path, result);
            });
        }, "track-properties");
        t.setDaemon(true);
        t.start();
    }

    private static String propertySize(long bytes) {
        if (bytes < 0) return "Размер неизвестен";
        if (bytes >= 1024 * 1024)
            return String.format(Locale.ROOT, "Размер: %.2f MB", bytes / (1024.0 * 1024.0));
        return "Размер: " + size(bytes);
    }

    private void showProperties(String path, MainActivity.TrackProperties result) {
        about.clear();
        if (path == null) addPara("Нет выбранного трека", 10, false);
        else {
            addPara(result == null ? MainActivity.displayName(path) : result.name, 10, true);
            if (result != null) {
                addPara(propertySize(result.size), 9, false);
                if (!result.tags.isEmpty()) addPara("", 8, false);
                for (java.util.Map.Entry<String,String> e : result.tags.entrySet()) {
                    addPara(e.getKey(), 9, true);
                    addPara(e.getValue(), 9, false);
                    addPara("", 7, false);
                }
                if (!result.embeddedText.isEmpty()) {
                    if (result.tags.isEmpty()) addPara("", 8, false);
                    addPara("Текст", 9, true);
                    for (String line : result.embeddedText.split("\n", -1)) addPara(line, 9, false);
                }
            }
        }
        scrollY = 0;
        invalidate();
    }

    private void drawAbout(Canvas c) {
        drawHeader(c, null, mode == PROPERTIES ? "Свойства" : "О приложении");
        c.save();
        c.clipRect(0, LIST_TOP, W, SOFT_Y);
        float y = LIST_TOP - scrollY;
        for (Line l : about) {
            if (y + l.h > LIST_TOP && y < SOFT_Y) {
                if (l.image && phoneImg != null) {
                    float ih = 40, iw = ih * phoneImg.getWidth() / phoneImg.getHeight();
                    bitmap(c, phoneImg, (W - iw) / 2, y + 4, iw, ih);
                } else if (l.s.length() > 0) {
                    text(c, l.s, W / 2, y + l.size, l.size, fg(), l.bold, Paint.Align.CENTER, 0);
                }
            }
            y += l.h;
        }
        c.restore();
        drawScrollbar(c);
    }

                                                                                    
    private void openFiles() {
        if (searchActive) act.closeInlineSearch();
        mode = FILES;
        pickImage = false;
        File d = act.lastDir != null ? new File(act.lastDir) : null;
        openDir(d);
    }

    boolean storageOk = false;

    private boolean isRemovableRoot(File d) {
        return d != null && roots.indexOf(d) > 0;
    }

    private String storageName(File f) {
        if (!isRemovableRoot(f)) return "Память телефона";
        return roots.size() > 2 ? "Карта памяти (" + f.getName() + ")" : "Карта памяти";
    }

    private void rememberFolderPosition() {
        if (pickImage || !storageOk || dir == null) return;
        String path = selected >= 0 && selected < entries.length
                ? entries[selected].getAbsolutePath() : null;
        folderPositions.put(dir, new FolderPosition(path, scrollY));
    }

    private void openChild(File f, int row) {
        if (searchActive) act.closeInlineSearch();
        selected = row;
        rememberFolderPosition();
        openDir(f);
    }

    private void showSelectedFileRow() {
        if (selected < 0) return;
        float top = 0;
        for (int k = 0; k < selected; k++) top += rowHeight(k);
        float bottom = top + rowHeight(selected);
        float height = SOFT_Y - LIST_TOP - 1;
        if (top < scrollY) scrollY = top;
        else if (bottom > scrollY + height) scrollY = bottom - height;
    }

    private boolean isDirectoryCached(File f) {
        return f != null && knownDirectories.contains(f.getAbsolutePath());
    }

    private static final class FolderResult {
        final File dir;
        final List<File> roots;
        final File[] entries;
        final int shortcutCount, listed;
        final java.util.HashSet<String> directoryPaths;
        final boolean available;
        final long listMs, prepareMs, sortMs;
        FolderResult(File dir, List<File> roots, File[] entries, int shortcutCount,
                     int listed, java.util.HashSet<String> directoryPaths, boolean available,
                     long listMs, long prepareMs, long sortMs) {
            this.dir=dir; this.roots=roots; this.entries=entries;
            this.shortcutCount=shortcutCount; this.listed=listed;
            this.directoryPaths=directoryPaths; this.available=available;
            this.listMs=listMs; this.prepareMs=prepareMs; this.sortMs=sortMs;
        }
    }

                                                                                 
    private FolderResult loadFolder(File requested, boolean access, boolean imageMode) {
        long start = SystemClock.elapsedRealtimeNanos();
        List<File> r = act.storageRoots();
        File d = StorageRoots.canonical(requested);
        if (d == null || StorageRoots.containingRoot(r, d) == null || !d.isDirectory())
            d = r.isEmpty() ? null : r.get(0);
        File[] l = null;
        if (access && d != null) {
            try { l = d.listFiles(); } catch (SecurityException ex) {
                Log.w("SGMP_DIR_TIMING", "Permission denied", ex);
            }
        }
        long listedAt = SystemClock.elapsedRealtimeNanos();
        if (Thread.currentThread().isInterrupted()) return null;
        int listed = l == null ? -1 : l.length;
        List<File> shortcuts = StorageRoots.shortcuts(r, d);
        List<File> out = new ArrayList<>();
        if (l != null) for (File item : l) {
            if (Thread.currentThread().isInterrupted()) return null;
            if (item.getName().startsWith(".")) continue;
            if (shortcuts.contains(item)) continue;
            if (java.nio.file.Files.isSymbolicLink(item.toPath())
                    && shortcuts.contains(StorageRoots.canonical(item))) continue;
            if (imageMode && !item.isDirectory() && !isImage(item.getName())) continue;
            out.add(item);
        }
        long preparedAt = SystemClock.elapsedRealtimeNanos();
        File[] arr = out.toArray(new File[0]);
        final java.util.IdentityHashMap<File, Boolean> types = new java.util.IdentityHashMap<>();
        java.util.HashSet<String> directories = new java.util.HashSet<>();
        for (File item : arr) {
            if (Thread.currentThread().isInterrupted()) return null;
            boolean folder = item.isDirectory();
            types.put(item, folder);
            if (folder) directories.add(item.getAbsolutePath());
        }
        Arrays.sort(arr, (x, y) -> {
            boolean xDir = types.get(x), yDir = types.get(y);
            if (xDir != yDir) return xDir ? -1 : 1;
            return x.getName().compareToIgnoreCase(y.getName());
        });
        int shortcutCount = shortcuts.size();
        for (File item : shortcuts) directories.add(item.getAbsolutePath());
        shortcuts.addAll(Arrays.asList(arr));
        long sortedAt = SystemClock.elapsedRealtimeNanos();
        return new FolderResult(d, r, shortcuts.toArray(new File[0]), shortcutCount,
                listed, directories, access && (l != null || d == null),
                (listedAt-start)/1000000, (preparedAt-listedAt)/1000000,
                (sortedAt-preparedAt)/1000000);
    }

    private void openDir(File d) { openDir(d, null); }

    private void openDir(File requested, String returnPath) {
        openDir(requested, returnPath, false);
    }

    private void openDir(File requested, String returnPath, boolean centerPlayingFile) {
        final int generation = ++folderGeneration;
        if (folderTask != null) folderTask.cancel(true);
        final boolean access = act.hasStorageAccess();
        final boolean image = pickImage;
        final File previous = dir;
        final long started = SystemClock.elapsedRealtimeNanos();
        hideListWhileLoading = centerPlayingFile;
        folderLoading = true;
        folderTouch.interrupt();
        flingV = 0;
        storageOk = access;
        invalidate();
        folderTask = folderExecutor.submit(() -> {
            FolderResult result;
            try { result = loadFolder(requested, access, image); }
            catch (Exception e) {
                Log.e("SGMP_DIR_TIMING", "Unable to scan directory", e);
                result = null;
            }
            final FolderResult ready = result;
            post(() -> {
                if (generation != folderGeneration) return;                           
                folderLoading = false;
                if (ready == null) { flash("Ошибка чтения\\nпапки"); invalidate(); return; }
                if (!ready.available && previous != null && !previous.equals(ready.dir)) {
                    flash("Нет доступа\\nк папке"); invalidate(); return;
                }
                if (searchActive) act.closeInlineSearch();
                dir = ready.dir;
                roots = ready.roots;
                knownDirectories = ready.directoryPaths;
                entries = ready.entries;
                shortcutCount = ready.shortcutCount;
                storageOk = ready.available;
                selected = -1; scrollY = 0; flingV = 0;
                if (!image && storageOk && dir != null) {
                    FolderPosition saved = folderPositions.get(dir);
                    if (saved != null) scrollY = saved.scroll;
                    String target = returnPath != null ? returnPath : saved == null ? null : saved.path;
                    if (target != null)
                        for (int i=0; i<entries.length; i++)
                            if (target.equals(entries[i].getAbsolutePath())) {
                                selected = i; break;
                            }
                    if (returnPath != null && selected >= 0) {
                        if (centerPlayingFile) {
                            float top = 0;
                            for (int i = 0; i < selected; i++) top += rowHeight(i);
                            scrollY = top + rowHeight(selected) / 2f
                                    - (SOFT_Y - LIST_TOP) / 2f;
                        } else showSelectedFileRow();
                    }
                    clampScroll();
                }
                AppDiagnostics.i("SGMP_DIR_TIMING", "dir="+dir+" listed="+ready.listed
                        +" shown="+entries.length+" list_ms="+ready.listMs
                        +" prepare_ms="+ready.prepareMs+" sort_ms="+ready.sortMs
                        +" total_ms="+((SystemClock.elapsedRealtimeNanos()-started)/1000000));
                if (dir != null && storageOk) {
                    act.lastDir = dir.getAbsolutePath();
                    act.saveState();
                }
                invalidate();
            });
        });
    }

    private void tapFiles(float y) {
        if (!storageOk) {
            storageOk = act.hasStorageAccess();
            if (!storageOk) { act.requestStorageAccess(); return; }
            openDir(dir);
            return;
        }
        int i = rowAt(y);
        if (i < 0) return;
        File f = entries[i];
        if (i < shortcutCount) { openChild(f, i); return; }
        if (pickImage) {
            if (isDirectoryCached(f)) { openDir(f); return; }
            act.bgPath = f.getAbsolutePath();
            act.background = BG_CUSTOM;
            customBg = null; customFailed = false;
            act.saveState();
            pickImage = false;
            mode = PLAYER;
            if (background() != customBg) flash("Не удалось\nоткрыть картинку");
            else openBgMenu();
            invalidate();
            return;
        }
        if (checkable(f) && lastTapX > W - 26) {
                                                           
            String k = f.getAbsolutePath();
            if (!marked.remove(k)) marked.add(k);
            invalidate();
            return;
        }
        if (isDirectoryCached(f)) { openChild(f, i); return; }
        if (supported(f.getName())) {
                                                                                                       
            List<String> files = new ArrayList<String>();
            int idx = -1;
            for (File e : entries) {
                if (isDirectoryCached(e) || !supported(e.getName())) continue;
                if (e == f) idx = files.size();
                files.add(e.getAbsolutePath());
            }
            selected = i;
            rememberFolderPosition();
            if (searchActive) act.closeInlineSearch();
            act.playFolder(dir.getAbsolutePath(), files, idx);
            mode = PLAYER;
            marked.clear();
            invalidate();
            return;
        }
        selected = i;
        showSelectedFileRow();
        clampScroll();
        flash("Этот формат\nне поддерживается");
    }

                                                                   
    final LinkedHashSet<String> marked = new LinkedHashSet<String>();

    private boolean supported(String name) { return TrackScanner.format(name) != TrackScanner.UNKNOWN; }

    private boolean checkable(File f) { return isDirectoryCached(f) || supported(f.getName()); }

    void shutdownBrowserLoader() {
        folderGeneration++;
        if (folderTask != null) folderTask.cancel(true);
        folderLoading = false;
        folderExecutor.shutdownNow();
        thumbExec.shutdownNow();
        removeCallbacks(ticker);
    }

                                                                            
    void cancelFileScan() {
        Thread t = fileScan;
        fileScan = null;
        if (t != null) t.interrupt();
        fileScanAdding = false;
        fileScanPrepared = fileScanTotal = fileScanFound = 0;
        invalidate();
    }

                                                                                                   
    private void preparePlaylistBatch(final Thread job, final List<String> paths) {
        fileScanAdding = true;
        fileScanTotal = paths.size();
        fileScanPrepared = 0;
        invalidate();
        final List<String> staged = new ArrayList<String>(paths.size());
        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            public void run() {
                if (fileScan != job) return;
                int end = Math.min(fileScanPrepared + 100, paths.size());
                while (fileScanPrepared < end) {
                    staged.add(paths.get(fileScanPrepared++));
                }
                invalidate();
                if (fileScanPrepared < paths.size()) post(step[0]);
                else {
                    if (fileScan != job) return;
                    fileScan = null;
                    fileScanAdding = false;
                    act.addToPlaylistBatch(staged);
                    marked.clear(); filesBulkSelection = false;
                    invalidate();
                }
            }
        };
        post(step[0]);
    }

                                                                                            
    private void addFiles() {
        if (fileScan != null) return;
        final List<String> paths = new ArrayList<String>();
        if (!marked.isEmpty()) paths.addAll(marked);
        else if (selected >= shortcutCount && selected >= 0 && selected < entries.length) {
            File f = entries[selected];
            if (isDirectoryCached(f)) return;
            if (!supported(f.getName())) { flash("Этот формат\nне поддерживается"); return; }
            paths.add(f.getAbsolutePath());
        } else {
            flash("Отметь файлы\nили папки");
            return;
        }
        flingV = 0;
        fileScanFound = fileScanPrepared = fileScanTotal = 0;
        fileScanAdding = false;
        fileScan = new Thread(new Runnable() {
            public void run() {
                final Thread job = Thread.currentThread();
                final long[] lastUpdate = {0};
                final TrackScanner.Result result = TrackScanner.scan(paths, new TrackScanner.Progress() {
                    public void onFound(int found) {
                        fileScanFound = found;
                        long now = android.os.SystemClock.uptimeMillis();
                        if (now - lastUpdate[0] >= 120) {
                            lastUpdate[0] = now;
                            post(new Runnable() {
                                public void run() { if (fileScan == job) invalidate(); }
                            });
                        }
                    }
                });
                post(new Runnable() {
                    public void run() {
                        if (fileScan != job) return;
                        if (result.cancelled) { cancelFileScan(); return; }
                        if (result.unreadable > 0) {
                                                                                       
                            message = "Нет доступа к части\nфайлов: " + result.unreadable;
                            messageUntil = System.currentTimeMillis() + 2500;
                        }
                        if (result.paths.isEmpty()) {
                            fileScan = null;
                            fileScanAdding = false;
                            flash("Нет подходящих\nфайлов");
                            return;
                        }
                        preparePlaylistBatch(job, result.paths);
                    }
                });
            }
        }, "m65-file-scan");
        fileScan.start();
        invalidate();
    }

    private void flash(String m) {
        message = m;
        messageUntil = System.currentTimeMillis() + 1300;
        invalidate();
    }
}
