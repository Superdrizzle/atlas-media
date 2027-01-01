package com.superdrizzle.atlasmedia;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.ui.PlayerView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int NAVY = Color.parseColor("#050E24");
    static final int PANEL = Color.parseColor("#0D1D3D");
    static final int CYAN = Color.parseColor("#00D9FF");
    static final int TEXT = Color.parseColor("#F2F7FF");
    static final int MUTED = Color.parseColor("#9FB6D8");
    static final String VERSION = "1.0.5";

    Store store;
    Smb smb;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newFixedThreadPool(6);
    final LruCache<String, Bitmap> posters = new LruCache<>(64 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    FrameLayout root;
    LinearLayout browsePane;
    GridView grid;
    TextView titleView, statusView, crumbView;
    EditText searchBox;
    List<Smb.Entry> entries = new ArrayList<>();
    List<Smb.Entry> shown = new ArrayList<>();
    String curUrl = "", curPath = "", filter = "All";
    final List<String[]> stack = new ArrayList<>(); // {url,path}
    boolean adultUnlocked = false;
    boolean shareWriteWarned = false; // one clear read-only message per connection
    boolean reconnecting = false;
    final java.util.Set<String> metaAttempted = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    final java.util.Set<String> promoAttempted = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    // ---- media scan (background, resumable) ----
    final ExecutorService scanIo = Executors.newSingleThreadExecutor();
    volatile boolean scanRunning = false, scanCancel = false;
    volatile int scanTotal = 0, scanDone = 0, scanPosters = 0, scanMeta = 0;
    volatile String scanCurrent = "", scanRootLabel = "", scanStatus = "";
    volatile boolean scanPanelHidden = false;
    LinearLayout scanPanel;
    ProgressBar scanBar;
    TextView scanText;
    MediaPlayer audioPlayer;
    ExoPlayer exoPlayer;
    PlayerView videoView;
    Smb.Entry playingEntry;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        clearLegacyDeviceCache(); // metadata/posters belong on the share, not the device
        root = new FrameLayout(this);
        root.setBackgroundColor(NAVY);
        setContentView(root);
        // Persistent login: log in once, stay logged in. Auto-connect the
        // last share on launch; login screen only on failure or Log out.
        java.util.List<Smb.Creds> saved = store.shares();
        if (store.loggedIn() && !saved.isEmpty() && !saved.get(0).share.isEmpty()) {
            showConnecting(saved.get(0));
        } else {
            showLogin();
        }
        checkUpdate(false);
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    boolean tablet() { return getResources().getConfiguration().smallestScreenWidthDp >= 600; }

    // ---------- shared UI helpers ----------
    TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    Button btn(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        b.setTextColor(primary ? NAVY : TEXT);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(primary ? CYAN : PANEL);
        if (!primary) g.setStroke(dp(1), Color.parseColor("#23406E"));
        b.setBackground(g);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        return b;
    }
    EditText field(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(value == null ? "" : value);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setTextSize(16);
        e.setSingleLine(true);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12)); g.setColor(PANEL); g.setStroke(dp(1), Color.parseColor("#23406E"));
        e.setBackground(g);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        e.setLayoutParams(lp);
        return e;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    void bg(Runnable r) { io.execute(r); }
    void onUi(Runnable r) { ui.post(r); }

    // ---------- login ----------
    /** Auto-connect splash: retries, then login screen only if it truly fails. */
    void showConnecting(Smb.Creds c) {
        stopPlayback();
        root.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(24), dp(24), dp(24), dp(24));
        col.addView(label("◉  ATLAS MEDIA", 30, TEXT, true));
        TextView st = label("Connecting to " + c.label() + "…", 16, CYAN, false);
        st.setPadding(0, dp(12), 0, dp(16));
        col.addView(st);
        ProgressBar spin = new ProgressBar(this);
        col.addView(spin);
        Button cancel = btn("Log out", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.topMargin = dp(24);
        cancel.setLayoutParams(clp);
        cancel.setOnClickListener(v -> { store.logout(); smb = null; showLogin(); });
        col.addView(cancel);
        root.addView(col);
        bg(() -> {
            Exception last = null;
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    Smb s2 = new Smb(c);
                    s2.test();
                    onUi(() -> {
                        smb = s2; shareWriteWarned = false;
                        clearLegacyDeviceCache();
                        store.saveShare(c); // refreshes logged-in flag, synchronous
                        stack.clear(); curUrl = s2.rootUrl(); curPath = "";
                        showBrowse(); loadFolder();
                    });
                    return;
                } catch (Exception e) {
                    last = e;
                    if (attempt < 3) {
                        int a = attempt;
                        onUi(() -> st.setText("Reconnecting to " + c.label() + " (try " + (a + 1) + "/3)…"));
                        try { Thread.sleep(attempt * 2000L); } catch (InterruptedException ignored) {}
                    }
                }
            }
            Exception err = last;
            onUi(() -> { showLogin(); toast("Couldn't reconnect: " + friendly(err)); });
        });
    }

    /** Adult DB key fields + get-key links + test buttons (first run + Settings). */
    void addAdultKeyFields(LinearLayout col, EditText tpdb, EditText stashdb) {
        col.addView(label("Adult metadata databases", 15, TEXT, true));
        col.addView(label("Works without a key (Eporner search). ThePornDB/StashDB need your "
                + "own personal key — publisher keys can't be built into the app. "
                + "Posters/performer images are saved beside your content, in its folder on the share.", 13, MUTED, false));
        col.addView(tpdb);
        LinearLayout r1 = new LinearLayout(this);
        Button getTpdb = btn("Get ThePornDB key", false);
        getTpdb.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://theporndb.net/user/api-tokens"))));
        r1.addView(getTpdb, new LinearLayout.LayoutParams(0, -2, 1));
        Button testTpdb = btn("Test key", false);
        testTpdb.setOnClickListener(v -> bg(() -> {
            String r = Meta.testAdultKey("ThePornDB", tpdb.getText().toString());
            onUi(() -> toast(r));
        }));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1); lp1.leftMargin = dp(8);
        r1.addView(testTpdb, lp1);
        col.addView(r1);
        col.addView(stashdb);
        LinearLayout r2 = new LinearLayout(this);
        Button getStash = btn("Get StashDB key", false);
        getStash.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://stashdb.org/register"))));
        r2.addView(getStash, new LinearLayout.LayoutParams(0, -2, 1));
        Button testStash = btn("Test key", false);
        testStash.setOnClickListener(v -> bg(() -> {
            String r = Meta.testAdultKey("StashDB", stashdb.getText().toString());
            onUi(() -> toast(r));
        }));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, -2, 1); lp2.leftMargin = dp(8);
        r2.addView(testStash, lp2);
        col.addView(r2);
    }

    void showLogin() {
        stopPlayback();
        root.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(36), dp(24), dp(24));
        if (tablet()) col.setPadding(dp(120), dp(48), dp(120), dp(24));
        scroll.addView(col);
        root.addView(scroll);

        TextView logo = label("◉  ATLAS MEDIA", 30, TEXT, true);
        col.addView(logo);
        TextView tag = label("Scan your share, see your library.", 16, CYAN, false);
        tag.setPadding(0, dp(4), 0, dp(24));
        col.addView(tag);

        List<Smb.Creds> saved = store.shares();
        Smb.Creds first = saved.isEmpty() ? new Smb.Creds() : saved.get(0);
        EditText host = field("Server  (e.g. 192.168.1.10 or nas.local)", first.host, false);
        EditText share = field("Share  (e.g. Media — blank to list shares)", first.share, false);
        EditText user = field("Username", first.user, false);
        EditText pass = field("Password", "", true);
        EditText domain = field("Domain (optional)", first.domain, false);
        CheckBox guest = new CheckBox(this);
        guest.setText("Guest / anonymous"); guest.setTextColor(TEXT); guest.setChecked(first.guest);
        col.addView(host); col.addView(share); col.addView(user); col.addView(pass); col.addView(domain); col.addView(guest);
        Meta.Keys savedKeys = store.keys();
        EditText tpdbKey = field("ThePornDB API key (adult, optional)", savedKeys.theporndb, true);
        EditText stashKey = field("StashDB API key (adult, optional)", savedKeys.stashdb, true);
        addAdultKeyFields(col, tpdbKey, stashKey);

        ProgressBar spin = new ProgressBar(this);
        spin.setVisibility(View.GONE);
        Button connect = btn("Connect", true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(14);
        connect.setLayoutParams(clp);
        col.addView(connect);
        col.addView(spin);
        TextView err = label("", 14, Color.parseColor("#FF8A8A"), false);
        err.setPadding(0, dp(10), 0, 0);
        col.addView(err);

        connect.setOnClickListener(v -> {
            Smb.Creds c = new Smb.Creds();
            c.host = host.getText().toString().trim();
            c.share = share.getText().toString().trim();
            c.user = user.getText().toString().trim();
            c.pass = pass.getText().toString();
            if (c.pass.isEmpty() && !saved.isEmpty() && c.host.equals(first.host) && c.user.equals(first.user)) c.pass = first.pass;
            c.domain = domain.getText().toString().trim();
            c.guest = guest.isChecked();
            if (c.host.isEmpty()) { err.setText("Enter a server address."); return; }
            Meta.Keys nk = store.keys();
            nk.theporndb = tpdbKey.getText().toString().trim();
            nk.stashdb = stashKey.getText().toString().trim();
            store.setKeys(nk);
            spin.setVisibility(View.VISIBLE); err.setText("");
            bg(() -> {
                try {
                    Smb s = new Smb(c);
                    if (c.share.isEmpty()) {
                        List<String> shares = s.listShares();
                        onUi(() -> {
                            spin.setVisibility(View.GONE);
                            if (shares.isEmpty()) { err.setText("Connected, but no shares found. Type a share name."); return; }
                            new AlertDialog.Builder(this).setTitle("Choose a share")
                                    .setItems(shares.toArray(new String[0]), (d, w) -> {
                                        share.setText(shares.get(w));
                                        connect.performClick();
                                    }).show();
                        });
                        return;
                    }
                    s.test();
                    onUi(() -> {
                        spin.setVisibility(View.GONE);
                        smb = s;
                        shareWriteWarned = false;
                        clearLegacyDeviceCache();
                        store.saveShare(c);
                        stack.clear();
                        curUrl = s.rootUrl(); curPath = "";
                        showBrowse();
                        loadFolder();
                    });
                } catch (Exception e) {
                    onUi(() -> { spin.setVisibility(View.GONE); err.setText(friendly(e)); });
                }
            });
        });

        if (saved.size() > 1) {
            TextView h = label("Recent shares", 16, TEXT, true);
            h.setPadding(0, dp(24), 0, dp(8));
            col.addView(h);
            for (Smb.Creds c : saved) {
                Button b = btn(c.label() + (c.user.isEmpty() ? "" : "  ·  " + c.user), false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(8);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> {
                    host.setText(c.host); share.setText(c.share); user.setText(c.user);
                    domain.setText(c.domain); guest.setChecked(c.guest); pass.setText("");
                    connect.performClick();
                });
                col.addView(b);
            }
        }
        TextView foot = label("Support: buymeacoffee.com/Superdrizzle  ·  v" + VERSION, 13, MUTED, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(28), 0, 0);
        foot.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/Superdrizzle"))));
        col.addView(foot);
    }

    String friendly(Exception e) {
        String m = String.valueOf(e.getMessage());
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("logon") || low.contains("access") || low.contains("denied") || low.contains("auth"))
            return "Login failed — check username/password (or try Guest).";
        if (low.contains("timeout") || low.contains("unreachable") || low.contains("connect") || low.contains("unknownhost"))
            return "Can't reach that server — check the address and that you're on the same network.";
        if (low.contains("not found") || low.contains("no such")) return "Share not found — check the share name.";
        return "Connection failed: " + m;
    }

    // ---------- browse ----------
    void showBrowse() {
        root.removeAllViews();
        browsePane = new LinearLayout(this);
        browsePane.setOrientation(LinearLayout.VERTICAL);
        root.addView(browsePane);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(14), dp(16), dp(6));
        titleView = label("Atlas Media", 22, TEXT, true);
        top.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));
        Button scan = btn("Scan media", false);
        scan.setOnClickListener(v -> showScanOptions());
        top.addView(scan);
        Button settings = btn("⚙", false);
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(-2, -2);
        setLp.leftMargin = dp(8);
        settings.setLayoutParams(setLp);
        settings.setOnClickListener(v -> showSettings());
        top.addView(settings);
        Button disc = btn("Log out", false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.leftMargin = dp(8);
        disc.setLayoutParams(dlp);
        disc.setOnClickListener(v -> { store.logout(); smb = null; adultUnlocked = false; showLogin(); });
        top.addView(disc);
        browsePane.addView(top);

        crumbView = label("", 14, CYAN, false);
        crumbView.setPadding(dp(16), 0, dp(16), dp(6));
        browsePane.addView(crumbView);

        searchBox = field("Search this folder…", "", false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.leftMargin = dp(16); slp.rightMargin = dp(16); slp.bottomMargin = dp(8);
        searchBox.setLayoutParams(slp);
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            public void afterTextChanged(android.text.Editable s) {}
        });
        browsePane.addView(searchBox);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(12), 0, dp(12), dp(8));
        String[] filters = {"All", "Movies", "TV", "Music", "Adult", "Photos", "Folders"};
        for (String f : filters) {
            if (f.equals("Adult") && !store.adultEnabled()) continue;
            Button chip = btn(f, f.equals(filter));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                if (f.equals("Adult") && !adultUnlocked && !store.adultPin().isEmpty()) { askPin(() -> { filter = f; showBrowse(); applyFilter(); }); return; }
                filter = f; showBrowse(); applyFilter();
            });
            chips.addView(chip);
        }
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.addView(chips);
        browsePane.addView(hsv);

        statusView = label("", 14, MUTED, false);
        statusView.setPadding(dp(16), 0, dp(16), dp(6));
        browsePane.addView(statusView);

        buildScanPanel();
        browsePane.addView(scanPanel);
        refreshScanPanel();

        grid = new GridView(this);
        grid.setNumColumns(tablet() ? 5 : 3);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(16));
        grid.setPadding(dp(16), dp(4), dp(16), dp(16));
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, pos, id) -> { if (pos >= 0 && pos < shown.size()) openEntry(shown.get(pos)); });
        grid.setOnItemLongClickListener((parent, view, pos, id) -> { showDetail(shown.get(pos)); return true; });
        browsePane.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    void loadFolder() { loadFolder(false); }

    void loadFolder(boolean rollbackOnError) {
        statusView.setText("Scanning…");
        crumbView.setText(smb.creds().label() + (curPath.isEmpty() ? "" : "  /  " + curPath.replace("/", "  /  ")));
        final String url = curUrl, path = curPath;
        bg(() -> {
            try {
                List<Smb.Entry> list = smb.list(url, path, store.adultEnabled());
                sortEntries(list);
                onUi(() -> {
                    if (!url.equals(curUrl)) return;
                    entries = list;
                    applyFilter();
                    statusView.setText(list.size() + " items");
                });
            } catch (Exception e) {
                if (!reconnecting && smb != null) { // dropped session: reconnect once, stay logged in
                    reconnecting = true;
                    try {
                        Smb s2 = new Smb(smb.creds());
                        s2.test();
                        smb = s2; reconnecting = false;
                        loadFolder(rollbackOnError);
                        return;
                    } catch (Exception ignored) { reconnecting = false; }
                }
                onUi(() -> {
                    if (!url.equals(curUrl)) return;
                    statusView.setText(friendly(e));
                    toast("Couldn't open that folder: " + friendly(e));
                    if (rollbackOnError && !stack.isEmpty()) {
                        String[] prev = stack.remove(stack.size() - 1);
                        curUrl = prev[0]; curPath = prev[1];
                        loadFolder(false);
                    }
                });
            }
        });
    }

    void sortEntries(List<Smb.Entry> list) {
        String s = store.sort();
        Collections.sort(list, (a, b) -> {
            if (a.dir != b.dir) return a.dir ? -1 : 1;
            switch (s) {
                case "Newest": return Long.compare(b.modified, a.modified);
                case "Year": return b.parsed.year.compareTo(a.parsed.year);
                case "Size": return Long.compare(b.size, a.size);
                default: return a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    void applyFilter() {
        if (grid == null) return;
        String q = searchBox == null ? "" : searchBox.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (Smb.Entry e : entries) {
            if (!q.isEmpty() && !e.name.toLowerCase(Locale.ROOT).contains(q)
                    && !e.parsed.title.toLowerCase(Locale.ROOT).contains(q)) continue;
            switch (filter) {
                case "Movies": if (!(e.parsed.kind == Parser.Kind.MOVIE)) continue; break;
                case "TV": if (e.parsed.kind != Parser.Kind.TV) continue; break;
                case "Music": if (e.parsed.kind != Parser.Kind.MUSIC) continue; break;
                case "Adult": if (e.parsed.kind != Parser.Kind.ADULT) continue; break;
                case "Photos": if (e.parsed.kind != Parser.Kind.PHOTO) continue; break;
                case "Folders": if (!e.dir) continue; break;
                default:
                    if (e.parsed.kind == Parser.Kind.ADULT && !adultUnlocked && !store.adultPin().isEmpty()) continue;
            }
            shown.add(e);
        }
        adapter.notifyDataSetChanged();
        if (statusView != null) statusView.setText(shown.size() + " of " + entries.size() + " items");
    }

    void openEntry(Smb.Entry e) {
        if (e.dir) {
            if (e.parsed.kind == Parser.Kind.ADULT && !adultUnlocked && !store.adultPin().isEmpty()) {
                askPin(() -> openEntry(e));
                return;
            }
            stack.add(new String[]{curUrl, curPath});
            curUrl = e.url.endsWith("/") ? e.url : e.url + "/";
            curPath = e.path;
            searchBox.setText("");
            loadFolder(true);
        } else if (Parser.isVideo(e.name) || Parser.isAudio(e.name)) {
            showDetail(e);
        } else if (Parser.isImage(e.name)) {
            showPhoto(e);
        } else {
            showDetail(e);
        }
    }

    @Override public void onBackPressed() {
        if (exoPlayer != null || audioPlayer != null) { stopPlayback(); showBrowse(); applyFilter(); return; }
        if (smb != null && !stack.isEmpty()) {
            String[] prev = stack.remove(stack.size() - 1);
            curUrl = prev[0]; curPath = prev[1];
            loadFolder();
            return;
        }
        if (smb != null && browsePane != null && browsePane.getParent() != null) { super.onBackPressed(); return; } // stay logged in
        super.onBackPressed();
    }

    // ---------- grid ----------
    final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return shown.size(); }
        public Object getItem(int i) { return shown.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int pos, View convert, ViewGroup parent) {
            Smb.Entry e = shown.get(pos);
            LinearLayout cell = new LinearLayout(MainActivity.this);
            cell.setOrientation(LinearLayout.VERTICAL);
            // Explicit cell tap: GridView item clicks can be swallowed by
            // child views, which left folders unopenable. Children never
            // take the tap; the whole poster cell opens the entry.
            cell.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setOnClickListener(v -> openEntry(e));
            cell.setOnLongClickListener(v -> { showDetail(e); return true; });
            ImageView img = new ImageView(MainActivity.this);
            int w = (getResources().getDisplayMetrics().widthPixels - dp(16) * 2 - dp(12) * (tablet() ? 4 : 2)) / (tablet() ? 5 : 3);
            boolean square = e.parsed.kind == Parser.Kind.MUSIC || e.parsed.kind == Parser.Kind.PHOTO;
            img.setLayoutParams(new LinearLayout.LayoutParams(w, square ? w : Math.round(w * 1.5f)));
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable bgd = new GradientDrawable();
            bgd.setCornerRadius(dp(14)); bgd.setColor(PANEL);
            img.setBackground(bgd);
            img.setClipToOutline(true);
            img.setImageBitmap(placeholder(e));
            img.setClickable(false); img.setFocusable(false);
            // Promo badges/icons over the poster: rating/year top, studio
            // logo + genre bottom (filled once metadata loads from share/API).
            FrameLayout posterFrame = new FrameLayout(MainActivity.this);
            posterFrame.setLayoutParams(new LinearLayout.LayoutParams(w, square ? w : Math.round(w * 1.5f)));
            img.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
            posterFrame.addView(img);
            TextView badge = label(badgeText(e), 11, TEXT, true);
            badge.setBackgroundColor(Color.parseColor("#B3050E24"));
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setVisibility(badgeText(e).isEmpty() ? View.GONE : View.VISIBLE);
            posterFrame.addView(badge, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
            ImageView studioLogo = new ImageView(MainActivity.this);
            studioLogo.setLayoutParams(new FrameLayout.LayoutParams(dp(44), dp(22), Gravity.BOTTOM | Gravity.END));
            studioLogo.setScaleType(ImageView.ScaleType.FIT_END);
            studioLogo.setBackgroundColor(Color.parseColor("#B3050E24"));
            studioLogo.setVisibility(View.GONE);
            posterFrame.addView(studioLogo);
            TextView genreBadge = label(genreText(e), 10, CYAN, false);
            genreBadge.setBackgroundColor(Color.parseColor("#B3050E24"));
            genreBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
            genreBadge.setMaxLines(1);
            genreBadge.setVisibility(genreText(e).isEmpty() ? View.GONE : View.VISIBLE);
            posterFrame.addView(genreBadge, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
            cell.addView(posterFrame);
            loadCardBadges(e, badge, genreBadge, studioLogo);
            String t = displayTitle(e);
            TextView name = label(t, 14, TEXT, true);
            name.setMaxLines(2);
            name.setPadding(0, dp(6), 0, 0);
            cell.addView(name);
            String sub = subtitle(e);
            if (!sub.isEmpty()) cell.addView(label(sub, 12, MUTED, false));
            loadPoster(e, img);
            return cell;
        }
    };

    String displayTitle(Smb.Entry e) {
        if (e.meta != null && !e.meta.title.isEmpty()) return e.meta.title;
        if (!e.parsed.title.isEmpty()) return e.parsed.title;
        return Parser.stripExt(e.name);
    }
    String subtitle(Smb.Entry e) {
        List<String> bits = new ArrayList<>();
        if (e.dir) bits.add("Folder");
        else bits.add(Parser.kindLabel(e.parsed.kind));
        String yr = e.meta != null && !e.meta.year.isEmpty() ? e.meta.year : e.parsed.year;
        if (!yr.isEmpty()) bits.add(yr);
        if (e.parsed.kind == Parser.Kind.TV && e.parsed.season >= 0)
            bits.add(String.format(Locale.ROOT, "S%02dE%02d", e.parsed.season, e.parsed.episode));
        if (!e.parsed.artist.isEmpty()) bits.add(e.parsed.artist);
        if (e.meta != null && !e.meta.rating.isEmpty()) bits.add("★ " + e.meta.rating);
        return String.join(" · ", bits);
    }

    String badgeText(Smb.Entry e) {
        List<String> bits = new ArrayList<>();
        if (e.meta != null && !e.meta.rating.isEmpty()) bits.add("★ " + e.meta.rating);
        String yr = e.meta != null && !e.meta.year.isEmpty() ? e.meta.year : e.parsed.year;
        if (!yr.isEmpty()) bits.add(yr);
        if (e.meta != null && !e.meta.contentRating.isEmpty()) bits.add(e.meta.contentRating);
        return String.join("  ", bits);
    }
    String genreText(Smb.Entry e) {
        if (e.meta == null) return "";
        String g = !e.meta.genres.isEmpty() ? e.meta.genres
                : (!e.meta.studio.isEmpty() ? e.meta.studio : e.meta.network);
        int cut = g.indexOf(',');
        if (cut > 0) g = g.substring(0, cut);
        int dot = g.indexOf('·');
        if (dot > 0) g = g.substring(0, dot).trim();
        return g.length() > 18 ? g.substring(0, 18) + "…" : g;
    }
    /** Fill card badges/icons once share/API metadata is in (SMB-first). */
    void loadCardBadges(Smb.Entry e, TextView badge, TextView genreBadge, ImageView studioLogo) {
        bg(() -> {
            if (store.saveToShare()) ShareMeta.load(smb, e);
            if ((e.meta == null || !e.meta.found()) && store.metadataEnabled()
                    && e.parsed.kind != Parser.Kind.PHOTO) ensureMeta(e);
            if (e.meta != null && e.meta.found()) downloadAllPromo(e);
            onUi(() -> {
                badge.setText(badgeText(e));
                badge.setVisibility(badgeText(e).isEmpty() ? View.GONE : View.VISIBLE);
                genreBadge.setText(genreText(e));
                genreBadge.setVisibility(genreText(e).isEmpty() ? View.GONE : View.VISIBLE);
            });
            if (e.shareStudioLogoFile != null && !e.shareStudioLogoFile.isEmpty()) {
                byte[] data = ShareMeta.loadImage(smb, e.shareStudioLogoFile);
                if (data != null) {
                    Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (b != null) onUi(() -> { studioLogo.setImageBitmap(b); studioLogo.setVisibility(View.VISIBLE); });
                }
            }
        });
    }

    Bitmap placeholder(Smb.Entry e) {
        String key = "ph:" + e.url;
        Bitmap cached = posters.get(key);
        if (cached != null) return cached;
        int w = 300, h = 450;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int[] hues = {0xFF0D2B52, 0xFF123B6E, 0xFF0A4A5E, 0xFF1B2A5E, 0xFF083344};
        p.setColor(hues[Math.abs(e.name.hashCode()) % hues.length]);
        c.drawRect(0, 0, w, h, p);
        p.setColor(CYAN); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
        c.drawCircle(w / 2f, h / 2f - 40, 62, p);
        p.setStyle(Paint.Style.FILL);
        String icon = e.dir ? "▦" : Parser.isAudio(e.name) ? "♪" : Parser.isImage(e.name) ? "▣" : "▶";
        p.setTextSize(64); p.setTextAlign(Paint.Align.CENTER); p.setColor(TEXT);
        c.drawText(icon, w / 2f, h / 2f - 18, p);
        p.setTextSize(24); p.setColor(MUTED);
        String t = displayTitle(e);
        if (t.length() > 22) t = t.substring(0, 22) + "…";
        c.drawText(t, w / 2f, h / 2f + 70, p);
        posters.put(key, b);
        return b;
    }

    // ---------- posters / metadata ----------
    void loadPoster(Smb.Entry e, ImageView img) {
        Bitmap cached = posters.get(e.posterKey());
        if (cached != null) { img.setImageBitmap(cached); return; }
        img.setTag(e.posterKey());
        bg(() -> {
            Bitmap b = fetchPoster(e);
            if (b != null) {
                posters.put(e.posterKey(), b);
                onUi(() -> { if (e.posterKey().equals(img.getTag())) img.setImageBitmap(b); });
            }
        });
    }

    Bitmap fetchPoster(Smb.Entry e) {
        try {
            // 1) SMB first: artwork + metadata saved on the share by any device.
            if (store.saveToShare()) {
                ShareMeta.load(smb, e);
                byte[] saved = ShareMeta.loadImage(smb, e.shareImageFile);
                if (saved != null) {
                    Bitmap b = BitmapFactory.decodeByteArray(saved, 0, saved.length);
                    if (b != null) {
                        if (e.meta != null && store.metadataEnabled()) downloadAllPromo(e);
                        return scaleDown(b, 600);
                    }
                }
            }
            // 2) Generate/fetch, then save the picture + JSON back to the share.
            Bitmap b = null;
            boolean thumbnail = false;
            if (e.dir) {
                // Folder image = best promo art: own metadata backdrop/banner/
                // logo/poster first, else children promo collage (folderArt).
                if (store.metadataEnabled()) ensureMeta(e);
                if (e.meta != null && e.meta.found()) {
                    downloadAllPromo(e);
                    String best = !e.shareBackdropFile.isEmpty() ? e.shareBackdropFile
                            : !e.shareBannerFile.isEmpty() ? e.shareBannerFile
                            : !e.shareImageFile.isEmpty() ? e.shareImageFile : e.shareLogoFile;
                    byte[] data = ShareMeta.loadImage(smb, best);
                    if (data != null) b = BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (b != null) { e.shareImageFile = best; return scaleDown(b, 600); }
                }
                b = folderArt(e); thumbnail = true;
            }
            else if (Parser.isImage(e.name)) { b = smbBitmap(e.url, 600); thumbnail = true; }
            else if (Parser.isAudio(e.name)) {
                b = embeddedArt(e);
                if (b == null) b = metaPoster(e);
            } else if (Parser.isVideo(e.name)) {
                b = metaPoster(e);
                if (b == null) { b = videoFrame(e); thumbnail = true; }
            }
            if (b != null) saveArtworkToShare(e, b, thumbnail);
            return b;
        } catch (Exception ex) { return null; }
    }

    /** Save artwork (JPEG) + metadata JSON beside the content on the share. */
    void saveArtworkToShare(Smb.Entry e, Bitmap b, boolean thumbnail) {
        if (!store.saveToShare() || smb == null) return;
        // Internet posters are saved as their original downloaded bytes in
        // metaPoster(); here we save generated/embedded/folder/photo art.
        if (!e.shareImageFile.isEmpty()
                && ShareMeta.loadImage(smb, e.shareImageFile) != null) {
            ShareMeta.save(smb, e);
            return;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!b.compress(Bitmap.CompressFormat.JPEG, 88, out)) return;
        String rel = ShareMeta.artFile(e, thumbnail, "jpg");
        if (ShareMeta.saveImage(smb, rel, out.toByteArray())) {
            e.shareImageFile = rel;
            if (!ShareMeta.save(smb, e)) warnReadOnlyOnce();
        } else {
            warnReadOnlyOnce();
        }
    }

    void warnReadOnlyOnce() {
        if (shareWriteWarned) return;
        shareWriteWarned = true;
        onUi(() -> toast("This share is read-only, so Atlas Media can't save metadata "
                + "sidecars beside your content. Posters show for this session only — "
                + "nothing is saved on your device. Make the share writable to keep them."));
    }

    /** Migration: delete the old on-device poster/metadata cache (v1.0.0). */
    void clearLegacyDeviceCache() {
        bg(() -> {
            File[] files = getCacheDir().listFiles();
            if (files == null) return;
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("poster_") || n.startsWith("meta_")) f.delete();
            }
        });
    }

    Bitmap folderArt(Smb.Entry e) {
        try {
            List<Smb.Entry> kids = smb.list(e.url, e.path, store.adultEnabled());
            List<Bitmap> arts = new ArrayList<>();
            for (Smb.Entry k : kids) {
                if (arts.size() >= 4) break;
                if (!k.dir && Parser.isImage(k.name)
                        && k.name.toLowerCase(Locale.ROOT).matches(".*(poster|cover|folder|front).*")) {
                    Bitmap b = smbBitmap(k.url, 600);
                    if (b != null) return b;
                }
            }
            for (Smb.Entry k : kids) {
                if (arts.size() >= 4) break;
                if (k.dir) continue;
                Bitmap b = null;
                // Children promo art first (saved poster/backdrop/logo on share).
                if (store.saveToShare()) {
                    ShareMeta.load(smb, k);
                    String best = !k.shareImageFile.isEmpty() ? k.shareImageFile
                            : !k.shareBackdropFile.isEmpty() ? k.shareBackdropFile : k.shareLogoFile;
                    byte[] data = ShareMeta.loadImage(smb, best);
                    if (data != null) b = BitmapFactory.decodeByteArray(data, 0, data.length);
                }
                if (b == null && store.metadataEnabled()
                        && (Parser.isVideo(k.name) || Parser.isAudio(k.name))) {
                    ensureMeta(k);
                    if (k.meta != null && k.meta.found()) {
                        downloadAllPromo(k);
                        byte[] data = ShareMeta.loadImage(smb, k.shareImageFile);
                        if (data != null) b = BitmapFactory.decodeByteArray(data, 0, data.length);
                    }
                }
                if (b == null && Parser.isImage(k.name)) b = smbBitmap(k.url, 300);
                else if (b == null && Parser.isAudio(k.name)) b = embeddedArt(k);
                else if (b == null && Parser.isVideo(k.name)) b = videoFrame(k);
                if (b != null) arts.add(scaleDown(b, 400));
            }
            if (arts.size() == 1) return arts.get(0);
            if (arts.size() > 1) return collage(arts);
            // empty/media-less folder: metadata by folder name (movie/album folders)
            return metaPoster(e);
        } catch (Exception ex) { return null; }
    }

    Bitmap collage(List<Bitmap> arts) {
        int w = 400, h = 600;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int[][] cells = {{0, 0}, {w / 2, 0}, {0, h / 2}, {w / 2, h / 2}};
        for (int i = 0; i < Math.min(4, arts.size()); i++) {
            Bitmap a = arts.get(i);
            float scale = Math.max((w / 2f) / a.getWidth(), (h / 2f) / a.getHeight());
            Bitmap scaled = Bitmap.createScaledBitmap(a, Math.round(a.getWidth() * scale), Math.round(a.getHeight() * scale), true);
            c.save();
            c.clipRect(cells[i][0], cells[i][1], cells[i][0] + w / 2, cells[i][1] + h / 2);
            c.drawBitmap(scaled, cells[i][0] - (scaled.getWidth() - w / 2) / 2f,
                    cells[i][1] - (scaled.getHeight() - h / 2) / 2f, null);
            c.restore();
        }
        return out;
    }

    Bitmap metaPoster(Smb.Entry e) {
        if (!store.metadataEnabled()) return null;
        ensureMeta(e);
        if (e.meta == null) return null;
        Bitmap poster = downloadAndSaveToShare(e, e.meta.posterUrl, false);
        downloadAllPromo(e);
        if (poster == null && !e.shareImageFile.isEmpty()) {
            byte[] data = ShareMeta.loadImage(smb, e.shareImageFile);
            if (data != null) poster = BitmapFactory.decodeByteArray(data, 0, data.length);
        }
        return poster == null ? null : scaleDown(poster, 600);
    }

    /**
     * Download a poster/backdrop picture and save the original bytes to
     * a sidecar picture beside the content on the share, then update
     * the item JSON. Returns the decoded bitmap for display either way.
     */
    Bitmap downloadAndSaveToShare(Smb.Entry e, String url, boolean backdrop) {
        if (url == null || url.isEmpty()) return null;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "AtlasMedia/1.0");
            if (c.getResponseCode() != 200) return null;
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > 24 * 1024 * 1024) return null;
                    out.write(buf, 0, n);
                }
                data = out.toByteArray();
            }
            if (store.saveToShare() && smb != null) {
                String ext = ShareMeta.imageExt(url, c.getContentType());
                String rel = backdrop ? ShareMeta.backdropFile(e, ext)
                        : ShareMeta.artFile(e, false, ext);
                if (ShareMeta.saveImage(smb, rel, data)) {
                    if (backdrop) e.shareBackdropFile = rel; else e.shareImageFile = rel;
                    if (!ShareMeta.save(smb, e)) warnReadOnlyOnce();
                } else {
                    warnReadOnlyOnce();
                }
            }
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
            return b == null ? null : scaleDown(b, backdrop ? 1280 : 600);
        } catch (Exception ex) { return null; }
    }

    /** Download EVERY promotional image the API offered and save it to the
     *  share: backdrop, banner, title logo, studio/network logo, gallery
     *  screenshots/stills/extra art, cast headshots. SMB-first: anything
     *  already saved is never refetched. */
    void downloadAllPromo(Smb.Entry e) {
        if (e.meta == null || !store.saveToShare() || smb == null) return;
        if (!promoAttempted.add(e.path)) return; // once per session; SMB files persist
        if (!e.meta.backdropUrl.isEmpty() && e.shareBackdropFile.isEmpty())
            downloadAndSaveToShare(e, e.meta.backdropUrl, true);
        if (!e.meta.bannerUrl.isEmpty() && e.shareBannerFile.isEmpty())
            e.shareBannerFile = downloadPromoFile(e, e.meta.bannerUrl, "banner");
        if (!e.meta.logoUrl.isEmpty() && e.shareLogoFile.isEmpty())
            e.shareLogoFile = downloadPromoFile(e, e.meta.logoUrl, "logo");
        if (!e.meta.studioLogoUrl.isEmpty() && e.shareStudioLogoFile.isEmpty())
            e.shareStudioLogoFile = downloadPromoFile(e, e.meta.studioLogoUrl, "studio");
        for (int i = 0; i < e.meta.galleryUrls.size(); i++) {
            if (i < e.shareGalleryFiles.size()
                    && ShareMeta.loadImage(smb, e.shareGalleryFiles.get(i)) != null) continue;
            String rel = downloadPromoFile(e, e.meta.galleryUrls.get(i), "gallery-" + i);
            if (!rel.isEmpty()) {
                while (e.shareGalleryFiles.size() <= i) e.shareGalleryFiles.add("");
                e.shareGalleryFiles.set(i, rel);
            }
        }
        downloadPerformerImages(e);
        if (!ShareMeta.save(smb, e)) warnReadOnlyOnce();
    }

    /** Download one promo picture, save original bytes beside the content,
     *  return the share-relative file ("" on failure/read-only). */
    String downloadPromoFile(Smb.Entry e, String url, String kind) {
        if (url == null || url.isEmpty()) return "";
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "AtlasMedia/" + VERSION);
            if (c.getResponseCode() != 200) return "";
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > 24 * 1024 * 1024) return "";
                    out.write(buf, 0, n);
                }
                data = out.toByteArray();
            }
            if (data.length == 0) return "";
            String ext = ShareMeta.imageExt(url, c.getContentType());
            String rel;
            if (kind.equals("banner")) rel = ShareMeta.bannerFile(e, ext);
            else if (kind.equals("logo")) rel = ShareMeta.logoFile(e, ext);
            else if (kind.equals("studio")) rel = ShareMeta.studioLogoFile(e, ext);
            else rel = ShareMeta.galleryFile(e, Integer.parseInt(kind.substring(8)), ext);
            if (ShareMeta.saveImage(smb, rel, data)) return rel;
            warnReadOnlyOnce();
            return "";
        } catch (Exception ex) { return ""; }
    }

    /** Download performer images once, save beside the content on the
     *  share; already-saved files are never refetched. */
    void downloadPerformerImages(Smb.Entry e) {
        if (e.meta == null || e.meta.performerImageUrls.isEmpty()) return;
        if (!store.saveToShare() || smb == null) return;
        boolean changed = false;
        for (int i = 0; i < e.meta.performerImageUrls.size(); i++) {
            if (i < e.sharePerformerFiles.size()
                    && ShareMeta.loadImage(smb, e.sharePerformerFiles.get(i)) != null) continue;
            String url = e.meta.performerImageUrls.get(i);
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", "AtlasMedia/" + VERSION);
                if (c.getResponseCode() != 200) continue;
                byte[] data;
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384]; int n;
                    while ((n = in.read(buf)) > 0) {
                        if (out.size() + n > 24 * 1024 * 1024) break;
                        out.write(buf, 0, n);
                    }
                    data = out.toByteArray();
                }
                if (data.length == 0) continue;
                String rel = ShareMeta.performerFile(e, i, ShareMeta.imageExt(url, c.getContentType()));
                if (ShareMeta.saveImage(smb, rel, data)) {
                    while (e.sharePerformerFiles.size() <= i) e.sharePerformerFiles.add("");
                    e.sharePerformerFiles.set(i, rel);
                    changed = true;
                } else warnReadOnlyOnce();
            } catch (Exception ignored) {}
        }
        if (changed && !ShareMeta.save(smb, e)) warnReadOnlyOnce();
    }

    void ensureMeta(Smb.Entry e) {
        // v1.0.3 promo upgrade: metadata saved by older versions lacks
        // gallery/logo/banner/cast — refetch once per session to fill them.
        if (e.shareMetaFetched && e.meta != null && e.meta.found()
                && e.meta.galleryUrls.isEmpty() && e.meta.logoUrl.isEmpty()
                && e.meta.bannerUrl.isEmpty() && store.metadataEnabled()
                && metaAttempted.add("promo:" + e.path)) {
            Meta.Info fresh = Meta.fetch(e.parsed, store.keys());
            if (fresh.found()) {
                e.meta = fresh;
                if (store.saveToShare() && smb != null) ShareMeta.save(smb, e);
            }
            return;
        }
        if (e.shareMetaFetched && e.meta != null && e.meta.found()) return;
        // SMB first: metadata saved on the share wins, no internet needed.
        if (store.saveToShare()) {
            ShareMeta.load(smb, e);
            if (e.shareMetaFetched && e.meta != null && e.meta.found()) return;
        }
        if (!store.metadataEnabled()) return;
        // Empty result saved earlier (no key then / no match) retries once per
        // session — adding a key or the keyless source can now fill it in.
        if (e.shareMetaFetched && !metaAttempted.add(e.path)) return;
        metaAttempted.add(e.path);
        e.meta = Meta.fetch(e.parsed, store.keys());
        e.shareMetaFetched = true;
        if (store.saveToShare() && smb != null && !ShareMeta.save(smb, e))
            warnReadOnlyOnce();
    }

    Bitmap smbBitmap(String url, int maxDim) {
        try (InputStream in = smb.openStream(url)) {
            Bitmap b = BitmapFactory.decodeStream(in);
            return b == null ? null : scaleDown(b, maxDim);
        } catch (Exception e) { return null; }
    }

    Bitmap scaleDown(Bitmap b, int maxDim) {
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= maxDim) return b;
        float s = (float) maxDim / m;
        return Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * s), Math.round(b.getHeight() * s), true);
    }

    Bitmap videoFrame(Smb.Entry e) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            String proxy = ProxyServer.get().register(smb, e.url, e.name);
            r.setDataSource(proxy, new java.util.HashMap<>());
            Bitmap b = r.getFrameAtTime(10_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = r.getFrameAtTime(0);
            return b == null ? null : scaleDown(b, 600);
        } catch (Exception ex) { return null; }
        finally { try { r.release(); } catch (Exception ignored) {} }
    }

    Bitmap embeddedArt(Smb.Entry e) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            String proxy = ProxyServer.get().register(smb, e.url, e.name);
            r.setDataSource(proxy, new java.util.HashMap<>());
            byte[] pic = r.getEmbeddedPicture();
            if (pic != null) {
                Bitmap b = BitmapFactory.decodeByteArray(pic, 0, pic.length);
                if (b != null) return scaleDown(b, 600);
            }
            String artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (artist != null && e.parsed.artist.isEmpty()) e.parsed.artist = artist;
            if (album != null && e.parsed.album.isEmpty()) e.parsed.album = album;
            if (title != null && !title.isEmpty()) e.parsed.title = title;
            return null;
        } catch (Exception ex) { return null; }
        finally { try { r.release(); } catch (Exception ignored) {} }
    }


    // ---------- scan media ----------
    /** Scan options: current folder (recursive), whole share, resume. */
    void showScanOptions() {
        if (smb == null) { toast("Connect to a share first."); return; }
        java.util.List<String> opts = new ArrayList<>();
        java.util.List<Runnable> acts = new ArrayList<>();
        if (scanRunning) {
            opts.add("Show scan progress (" + scanDone + "/" + scanTotal + ")");
            acts.add(() -> { scanPanelHidden = false; if (scanPanel != null) scanPanel.setVisibility(View.VISIBLE); refreshScanPanel(); });
            opts.add("Cancel scan");
            acts.add(() -> { scanCancel = true; toast("Cancelling scan… progress is saved to resume."); });
        } else {
            String folder = curPath.isEmpty() ? "whole share" : curPath;
            opts.add("Scan current folder: " + folder + " (recursive)");
            acts.add(() -> startScan(curUrl, curPath, folder, null));
            if (!curPath.isEmpty()) {
                opts.add("Scan whole share (recursive)");
                acts.add(() -> startScan(smb.rootUrl(), "", "whole share", null));
            }
            JSONObject saved = savedScanState();
            if (saved != null) {
                opts.add("Resume scan: " + saved.optString("rootLabel", "share")
                        + " (" + saved.optInt("done") + "/" + saved.optInt("total") + ")");
                acts.add(() -> resumeScan(saved));
                opts.add("Discard saved scan progress");
                acts.add(() -> { store.clearScanState(); toast("Saved scan progress discarded."); });
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Scan media — posters & metadata beside content")
                .setItems(opts.toArray(new String[0]), (d, i) -> acts.get(i).run())
                .setNegativeButton("Close", null)
                .show();
    }

    void buildScanPanel() {
        scanPanel = new LinearLayout(this);
        scanPanel.setOrientation(LinearLayout.VERTICAL);
        scanPanel.setPadding(dp(16), dp(8), dp(16), dp(8));
        scanPanel.setBackgroundColor(PANEL);
        scanText = label("", 13, TEXT, false);
        scanPanel.addView(scanText);
        scanBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        scanBar.setMax(1); scanBar.setProgress(0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(6); blp.bottomMargin = dp(6);
        scanBar.setLayoutParams(blp);
        scanPanel.addView(scanBar);
        LinearLayout row = new LinearLayout(this);
        Button cancel = btn("Cancel scan", false);
        cancel.setOnClickListener(v -> {
            if (scanRunning) { scanCancel = true; toast("Cancelling… progress saved, resume anytime."); }
            else { scanStatus = ""; store.clearScanState(); refreshScanPanel(); }
        });
        row.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1));
        Button hide = btn("Hide (keeps scanning)", false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, -2, 1);
        hlp.leftMargin = dp(8);
        hide.setLayoutParams(hlp);
        hide.setOnClickListener(v -> { scanPanelHidden = true; scanPanel.setVisibility(View.GONE); toast("Scan continues in background — Scan media shows progress."); });
        row.addView(hide);
        scanPanel.addView(row);
        scanPanel.setVisibility(View.GONE);
    }

    void refreshScanPanel() {
        if (scanPanel == null || scanText == null) return;
        if (!scanRunning && scanStatus.isEmpty()) { scanPanel.setVisibility(View.GONE); return; }
        if (scanPanelHidden && scanRunning) { scanPanel.setVisibility(View.GONE); return; }
        scanPanel.setVisibility(View.VISIBLE);
        scanBar.setMax(Math.max(1, scanTotal));
        scanBar.setProgress(Math.min(scanDone, Math.max(1, scanTotal)));
        String head = scanRunning
                ? "Scanning " + scanRootLabel + ": " + scanDone + "/" + scanTotal
                  + "  ·  posters saved " + scanPosters + "  ·  metadata saved " + scanMeta
                : scanStatus;
        scanText.setText(head + (scanCurrent.isEmpty() ? "" : "\n" + scanCurrent));
    }

    JSONObject savedScanState() {
        try {
            String s = store.scanState();
            if (s == null || s.isEmpty()) return null;
            JSONObject o = new JSONObject(s);
            return o.optJSONArray("queue") != null && o.optJSONArray("queue").length() > 0 ? o : null;
        } catch (Exception e) { return null; }
    }

    void persistScanState(List<Smb.Entry> queue, int fromIndex) {
        try {
            JSONObject o = new JSONObject();
            o.put("rootLabel", scanRootLabel);
            o.put("total", scanTotal); o.put("done", scanDone);
            o.put("posters", scanPosters); o.put("metadata", scanMeta);
            org.json.JSONArray q = new org.json.JSONArray();
            for (int i = fromIndex; i < queue.size(); i++) {
                Smb.Entry e = queue.get(i);
                JSONObject x = new JSONObject();
                x.put("name", e.name); x.put("path", e.path);
                x.put("url", e.url); x.put("dir", e.dir);
                q.put(x);
            }
            o.put("queue", q);
            store.setScanState(o.toString());
        } catch (Exception ignored) {}
    }

    void resumeScan(JSONObject saved) {
        try {
            List<Smb.Entry> queue = new ArrayList<>();
            org.json.JSONArray q = saved.optJSONArray("queue");
            for (int i = 0; i < q.length(); i++) {
                JSONObject x = q.getJSONObject(i);
                Smb.Entry e = new Smb.Entry();
                e.name = x.optString("name"); e.path = x.optString("path");
                e.url = x.optString("url"); e.dir = x.optBoolean("dir");
                String parent = e.path.contains("/")
                        ? e.path.substring(0, e.path.lastIndexOf('/')) : "";
                e.parsed = Parser.parse(e.name, parent, store.adultEnabled());
                if (e.dir) {
                    Parser.Kind fk = Parser.folderKind(e.name, parent, store.adultEnabled());
                    e.parsed.kind = fk == Parser.Kind.FOLDER ? Parser.Kind.FOLDER : fk;
                }
                queue.add(e);
            }
            scanTotal = saved.optInt("total", queue.size());
            scanDone = saved.optInt("done", 0);
            scanPosters = saved.optInt("posters", 0);
            scanMeta = saved.optInt("metadata", 0);
            startScan(null, null, saved.optString("rootLabel", "share"), queue);
        } catch (Exception e) {
            toast("Couldn't resume scan: " + friendly(e));
        }
    }

    /** Background scan: count first (scanned/total), then fetch/save
     *  metadata + posters as sidecars beside each item. Runs on its own
     *  thread — browsing continues; progress persists for resume. */
    void startScan(String rootUrl, String rootPath, String rootLabel, List<Smb.Entry> resumeQueue) {
        if (scanRunning) { toast("A scan is already running."); return; }
        if (!store.saveToShare())
            toast("Share-saving is off in Settings — scan will fetch but not save sidecars.");
        scanRunning = true; scanCancel = false; scanPanelHidden = false;
        scanRootLabel = rootLabel; scanStatus = "";
        if (resumeQueue == null) { scanTotal = 0; scanDone = 0; scanPosters = 0; scanMeta = 0; }
        scanCurrent = resumeQueue == null ? "Counting media…" : "Resuming…";
        if (scanPanel != null) scanPanel.setVisibility(View.VISIBLE);
        refreshScanPanel();
        final Smb scanSmb = smb;
        scanIo.execute(() -> {
            List<Smb.Entry> queue = resumeQueue;
            try {
                if (queue == null) {
                    queue = new ArrayList<>();
                    crawlForScan(scanSmb, rootUrl, rootPath, queue, new java.util.HashSet<>(), 0);
                    scanTotal = queue.size();
                    persistScanState(queue, 0);
                }
                for (int i = 0; i < queue.size(); i++) {
                    if (scanCancel) {
                        persistScanState(queue, i);
                        scanStatus = "Scan paused at " + scanDone + "/" + scanTotal
                                + " — resume from Scan media.";
                        break;
                    }
                    Smb.Entry e = queue.get(i);
                    scanCurrent = e.path;
                    onUi(this::refreshScanPanel);
                    scanOne(e);
                    scanDone++;
                    if (scanDone % 10 == 0) persistScanState(queue, i + 1);
                    onUi(this::refreshScanPanel);
                }
                if (!scanCancel) {
                    store.clearScanState();
                    scanStatus = "Scan complete: " + scanDone + "/" + scanTotal
                            + "  ·  posters saved " + scanPosters
                            + "  ·  metadata saved " + scanMeta;
                    scanCurrent = "";
                    onUi(() -> { toast(scanStatus); loadFolder(); });
                }
            } catch (Exception ex) {
                if (queue != null) persistScanState(queue, Math.min(scanDone, queue.size()));
                scanStatus = "Scan stopped: " + friendly(ex) + " — resume from Scan media.";
                onUi(() -> toast(scanStatus));
            } finally {
                scanRunning = false; scanPanelHidden = false;
                onUi(this::refreshScanPanel);
            }
        });
    }

    void crawlForScan(Smb s, String url, String path, List<Smb.Entry> out,
                      java.util.Set<String> visited, int depth) throws Exception {
        if (scanCancel || depth > 16 || !visited.add(path)) return;
        List<Smb.Entry> kids = s.list(url, path, store.adultEnabled());
        sortEntries(kids);
        for (Smb.Entry e : kids) {
            if (scanCancel) return;
            if (!store.adultEnabled() && isAdultPath(e.path)) continue; // adult off: skip subtree
            if (e.dir) {
                out.add(e);
                scanCurrent = "Counting: " + e.path;
                onUi(this::refreshScanPanel);
                crawlForScan(s, e.url, e.path, out, visited, depth + 1);
            } else if (Parser.isVideo(e.name) || Parser.isAudio(e.name) || Parser.isImage(e.name)) {
                out.add(e);
            }
            scanTotal = out.size();
        }
    }

    boolean isAdultPath(String path) {
        String p = ("/" + (path == null ? "" : path) + "/").toLowerCase(Locale.ROOT);
        return p.contains("/adult/") || p.contains("/xxx/") || p.contains("/nsfw/")
                || p.contains("/porn/") || p.contains("/erotic/") || p.contains("/18+/");
    }

    void scanOne(Smb.Entry e) {
        try {
            if (store.saveToShare()) ShareMeta.load(smb, e); // sidecar/legacy migration
            if (store.metadataEnabled() && e.parsed.kind != Parser.Kind.PHOTO) ensureMeta(e);
            Bitmap b = fetchPoster(e); // poster + all promo, saved beside content
            if (e.meta != null && e.meta.found()) downloadAllPromo(e);
            if (store.saveToShare() && smb != null) ShareMeta.save(smb, e);
            if (b != null && e.shareImageFile != null && !e.shareImageFile.isEmpty()) scanPosters++;
            if (e.shareMetaFetched || (e.meta != null && e.meta.found())) scanMeta++;
        } catch (Exception ignored) {}
    }

    // ---------- detail / play ----------
    void showDetail(Smb.Entry e) {
        bg(() -> {
            if (store.metadataEnabled() || store.saveToShare()) {
                if (store.saveToShare()) ShareMeta.load(smb, e);
                ensureMeta(e);
                if (e.meta != null && e.meta.found()) downloadAllPromo(e);
            }
            onUi(() -> {
                ScrollView scroll = new ScrollView(this);
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(20), dp(16), dp(20), dp(16));
                scroll.addView(col);
                // Hero: backdrop/banner promo art with title logo over it.
                FrameLayout hero = new FrameLayout(this);
                hero.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(240)));
                ImageView img = new ImageView(this);
                img.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setImageBitmap(posters.get(e.posterKey()) != null ? posters.get(e.posterKey()) : placeholder(e));
                hero.addView(img);
                String heroFile = !e.shareBackdropFile.isEmpty() ? e.shareBackdropFile
                        : !e.shareBannerFile.isEmpty() ? e.shareBannerFile : e.shareImageFile;
                loadShareImage(heroFile, img, 1280);
                if (heroFile.isEmpty()) loadPoster(e, img);
                img.setOnClickListener(v -> showFullscreenImage(heroFile, e));
                if (!e.shareLogoFile.isEmpty()) {
                    ImageView logo = new ImageView(this);
                    logo.setLayoutParams(new FrameLayout.LayoutParams(dp(200), dp(72),
                            Gravity.BOTTOM | Gravity.START));
                    logo.setScaleType(ImageView.ScaleType.FIT_START);
                    hero.addView(logo);
                    loadShareImage(e.shareLogoFile, logo, 600);
                }
                if (!e.shareStudioLogoFile.isEmpty()) {
                    ImageView slog = new ImageView(this);
                    slog.setLayoutParams(new FrameLayout.LayoutParams(dp(72), dp(36),
                            Gravity.TOP | Gravity.END));
                    slog.setScaleType(ImageView.ScaleType.FIT_END);
                    slog.setBackgroundColor(Color.parseColor("#B3050E24"));
                    hero.addView(slog);
                    loadShareImage(e.shareStudioLogoFile, slog, 400);
                }
                col.addView(hero);
                TextView t = label(displayTitle(e), 24, TEXT, true);
                t.setPadding(0, dp(14), 0, dp(4));
                col.addView(t);
                col.addView(label(subtitle(e), 14, CYAN, false));
                if (e.meta != null) {
                    if (!e.meta.tagline.isEmpty()) {
                        TextView tg = label("“" + e.meta.tagline + "”", 15, MUTED, false);
                        tg.setPadding(0, dp(6), 0, 0);
                        col.addView(tg);
                    }
                    addMetaLine(col, "Genres", e.meta.genres);
                    addMetaLine(col, "Studio", e.meta.studio);
                    addMetaLine(col, "Network", e.meta.network);
                    addMetaLine(col, "Released", e.meta.releaseDate);
                    addMetaLine(col, "Runtime", e.meta.runtime);
                    addMetaLine(col, "Rating", e.meta.rating.isEmpty() ? "" : "★ " + e.meta.rating);
                    addMetaLine(col, "Rated", e.meta.contentRating);
                    addMetaLine(col, "Cast", e.meta.cast);
                    addMetaLine(col, "Crew", e.meta.crew);
                    addMetaLine(col, "Tags", e.meta.tags);
                    if (!e.meta.overview.isEmpty()) {
                        TextView ov = label(e.meta.overview, 15, TEXT, false);
                        ov.setPadding(0, dp(10), 0, 0);
                        col.addView(ov);
                    }
                    if (!e.meta.trailerUrl.isEmpty()) {
                        Button trailer = btn("▶ Trailer", false);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
                        tlp.topMargin = dp(12);
                        trailer.setLayoutParams(tlp);
                        String tu = e.meta.trailerUrl;
                        trailer.setOnClickListener(v -> startActivity(
                                new Intent(Intent.ACTION_VIEW, Uri.parse(tu))));
                        col.addView(trailer);
                    }
                }
                col.addView(label(e.path + (e.size > 0 ? "  ·  " + humanSize(e.size) : "")
                        + (e.meta != null && !e.meta.source.isEmpty() ? "  ·  Metadata: " + e.meta.source : "")
                        + (store.saveToShare() ? "  ·  Saved on share: " + ShareMeta.metadataFile(e) : ""), 12, MUTED, false));

                // Gallery strip: every screenshot/still/extra promo image.
                List<String> gallery = new ArrayList<>();
                if (!e.shareImageFile.isEmpty()) gallery.add(e.shareImageFile);
                if (!e.shareBackdropFile.isEmpty() && !gallery.contains(e.shareBackdropFile)) gallery.add(e.shareBackdropFile);
                if (!e.shareBannerFile.isEmpty()) gallery.add(e.shareBannerFile);
                for (String g : e.shareGalleryFiles) if (g != null && !g.isEmpty()) gallery.add(g);
                if (gallery.size() > 1) {
                    TextView gh = label("Gallery (" + gallery.size() + ")", 16, TEXT, true);
                    gh.setPadding(0, dp(16), 0, dp(8));
                    col.addView(gh);
                    LinearLayout grow = new LinearLayout(this);
                    grow.setOrientation(LinearLayout.HORIZONTAL);
                    for (String rel : gallery) {
                        ImageView gv = new ImageView(this);
                        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(150), dp(100));
                        glp.rightMargin = dp(8);
                        gv.setLayoutParams(glp);
                        gv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        gv.setOnClickListener(v -> showFullscreenImage(rel, e));
                        grow.addView(gv);
                        loadShareImage(rel, gv, 500);
                    }
                    android.widget.HorizontalScrollView gsv = new android.widget.HorizontalScrollView(this);
                    gsv.addView(grow);
                    col.addView(gsv);
                }

                // Cast / performer row with names.
                if (e.sharePerformerFiles != null && !e.sharePerformerFiles.isEmpty()) {
                    TextView ch = label("Cast", 16, TEXT, true);
                    ch.setPadding(0, dp(16), 0, dp(8));
                    col.addView(ch);
                    LinearLayout prow = new LinearLayout(this);
                    prow.setOrientation(LinearLayout.HORIZONTAL);
                    for (int i = 0; i < e.sharePerformerFiles.size(); i++) {
                        String rel = e.sharePerformerFiles.get(i);
                        if (rel == null || rel.isEmpty()) continue;
                        LinearLayout cell = new LinearLayout(this);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(84), -2);
                        clp.rightMargin = dp(8);
                        cell.setLayoutParams(clp);
                        ImageView pv = new ImageView(this);
                        pv.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(112)));
                        pv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        pv.setOnClickListener(v -> showFullscreenImage(rel, e));
                        cell.addView(pv);
                        loadShareImage(rel, pv, 300);
                        String nm = e.meta != null && i < e.meta.castNames.size() ? e.meta.castNames.get(i) : "";
                        if (!nm.isEmpty()) {
                            TextView nv = label(nm, 11, MUTED, false);
                            nv.setMaxLines(2);
                            cell.addView(nv);
                        }
                        prow.addView(cell);
                    }
                    android.widget.HorizontalScrollView phsv = new android.widget.HorizontalScrollView(this);
                    phsv.addView(prow);
                    col.addView(phsv);
                }
                AlertDialog dlg = new AlertDialog.Builder(this).setView(scroll).create();
                if (!e.dir && (Parser.isVideo(e.name) || Parser.isAudio(e.name))) {
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, dp(16), 0, 0);
                    Button play = btn("▶ Play", true);
                    play.setOnClickListener(v -> { dlg.dismiss(); play(e); });
                    row.addView(play, new LinearLayout.LayoutParams(0, -2, 1));
                    Button ext = btn("External player", false);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                    lp.leftMargin = dp(8);
                    ext.setLayoutParams(lp);
                    ext.setOnClickListener(v -> { dlg.dismiss(); externalPlay(e); });
                    row.addView(ext);
                    col.addView(row);
                } else if (e.dir) {
                    Button open = btn("Open folder", true);
                    open.setOnClickListener(v -> { dlg.dismiss(); openEntry(e); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.topMargin = dp(16);
                    open.setLayoutParams(lp);
                    col.addView(open);
                }
                dlg.show();
            });
        });
    }

    void addMetaLine(LinearLayout col, String labelText, String value) {
        if (value == null || value.isEmpty()) return;
        TextView tv = label(labelText + ":  " + value, 14, MUTED, false);
        tv.setPadding(0, dp(4), 0, 0);
        col.addView(tv);
    }

    /** Load a share-saved promo image into a view (SMB, memory cache only). */
    void loadShareImage(String rel, ImageView view, int maxDim) {
        if (rel == null || rel.isEmpty() || smb == null) return;
        bg(() -> {
            byte[] data = ShareMeta.loadImage(smb, rel);
            if (data == null) return;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (b != null) onUi(() -> view.setImageBitmap(scaleDown(b, maxDim)));
        });
    }

    void showFullscreenImage(String rel, Smb.Entry e) {
        if (rel == null || rel.isEmpty()) return;
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundColor(Color.BLACK);
        img.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        AlertDialog dlg = new AlertDialog.Builder(this).setView(img).create();
        img.setOnClickListener(v -> dlg.dismiss());
        loadShareImage(rel, img, 2048);
        dlg.show();
    }

    String humanSize(long n) {
        if (n < 1024) return n + " B";
        String[] u = {"KB", "MB", "GB", "TB"};
        double v = n;
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(Locale.ROOT, "%.1f %s", v, u[i]);
    }

    void play(Smb.Entry e) {
        stopPlayback();
        playingEntry = e;
        bg(() -> {
            try {
                String proxy = ProxyServer.get().register(smb, e.url, e.name);
                if (store.saveToShare()) ShareMeta.load(smb, e);
                long resume = e.resumeMs;
                onUi(() -> {
                    if (Parser.isVideo(e.name)) playVideo(e, proxy, resume);
                    else playAudio(e, proxy, resume);
                });
            } catch (Exception ex) { onUi(() -> toast(friendly(ex))); }
        });
    }

    void playVideo(Smb.Entry e, String proxy, long resume) {
        root.removeAllViews();
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        frame.setKeepScreenOn(true);
        // ExoPlayer/Media3 on the platform MediaCodec stack: hardware
        // decoding (vendor c2.*/OMX.*.video.decoder) whenever the device
        // has a decoder for the codec (H.264/HEVC/VP9/AV1), MKV/MP4/TS
        // containers, streamed with Range seek from the SMB proxy.
        // Extension (software) renderers are off so it never silently
        // falls back to CPU decode; decoder fallback stays on so a second
        // hardware decoder is tried before giving up.
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector((mimeType, requiresSecureDecoder, requiresTunnelingDecoder) -> {
                    java.util.List<MediaCodecInfo> all = MediaCodecSelector.DEFAULT
                            .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
                    java.util.List<MediaCodecInfo> hw = new ArrayList<>();
                    for (MediaCodecInfo info : all) if (isHardwareCodec(info.name)) hw.add(info);
                    return hw.isEmpty() ? all : hw;
                });
        exoPlayer = new ExoPlayer.Builder(this, renderers)
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(15000, 60000, 2500, 5000).build())
                .build();
        videoView = new PlayerView(this);
        videoView.setPlayer(exoPlayer);
        videoView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        frame.addView(videoView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView t = label(displayTitle(e), 16, TEXT, true);
        t.setPadding(dp(16), dp(14), dp(16), dp(8));
        frame.addView(t, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        TextView decoder = label("Hardware decode…", 13, CYAN, false);
        decoder.setPadding(dp(16), dp(44), dp(16), dp(8));
        frame.addView(decoder, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(frame);
        exoPlayer.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onVideoDecoderInitialized(EventTime eventTime, String decoderName,
                    long initializedTimestampMs, long initializationDurationMs) {
                decoder.setText((isHardwareCodec(decoderName) ? "⚡ Hardware decode: " : "Software decode: ")
                        + decoderName);
            }
        });
        exoPlayer.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException error) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Couldn't play in-app")
                        .setMessage("This file's codec/container isn't supported by this "
                                + "device's hardware decoder.\n\n" + error.getMessage())
                        .setPositiveButton("External player", (d, w) -> { stopPlayback(); showBrowse(); applyFilter(); externalPlay(e); })
                        .setNegativeButton("Back", (d, w) -> { stopPlayback(); showBrowse(); applyFilter(); })
                        .show();
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) saveResume(e, 0);
            }
        });
        MediaItem item = new MediaItem.Builder()
                .setUri(Uri.parse(proxy))
                .setMimeType(ProxyServer.mime(e.name))
                .build();
        exoPlayer.setMediaItem(item);
        exoPlayer.prepare();
        if (resume > 5000) exoPlayer.seekTo(resume);
        exoPlayer.setPlayWhenReady(true);
    }

    static boolean isHardwareCodec(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return !n.startsWith("omx.google") && !n.startsWith("c2.android")
                && !n.contains(".sw.") && !n.endsWith(".sw");
    }

    void playAudio(Smb.Entry e, String proxy, long resume) {
        root.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(28), dp(40), dp(28), dp(28));
        root.addView(col);
        ImageView img = new ImageView(this);
        img.setLayoutParams(new LinearLayout.LayoutParams(dp(280), dp(280)));
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setImageBitmap(posters.get(e.posterKey()) != null ? posters.get(e.posterKey()) : placeholder(e));
        col.addView(img);
        loadPoster(e, img);
        TextView t = label(displayTitle(e), 24, TEXT, true);
        t.setGravity(Gravity.CENTER); t.setPadding(0, dp(18), 0, dp(4));
        col.addView(t);
        TextView sub = label(subtitle(e), 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        col.addView(sub);
        SeekBar seek = new SeekBar(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(24);
        seek.setLayoutParams(slp);
        col.addView(seek);
        Button toggle = btn("⏸ Pause", true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(200), -2);
        tlp.topMargin = dp(16);
        toggle.setLayoutParams(tlp);
        col.addView(toggle);

        audioPlayer = new MediaPlayer();
        try {
            audioPlayer.setDataSource(proxy);
            audioPlayer.setOnPreparedListener(mp -> {
                seek.setMax(mp.getDuration());
                if (resume > 5000 && resume < mp.getDuration() - 5000) mp.seekTo((int) resume);
                mp.start();
            });
            audioPlayer.setOnCompletionListener(mp -> saveResume(e, 0));
            audioPlayer.setOnErrorListener((mp, w, x) -> { toast("Couldn't play this audio in-app."); return true; });
            audioPlayer.prepareAsync();
        } catch (Exception ex) { toast(friendly(ex)); }
        toggle.setOnClickListener(v -> {
            if (audioPlayer == null) return;
            if (audioPlayer.isPlaying()) { audioPlayer.pause(); toggle.setText("▶ Play"); }
            else { audioPlayer.start(); toggle.setText("⏸ Pause"); }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user && audioPlayer != null) audioPlayer.seekTo(p);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        Handler tick = new Handler(Looper.getMainLooper());
        tick.post(new Runnable() {
            public void run() {
                if (audioPlayer != null) {
                    try { seek.setProgress(audioPlayer.getCurrentPosition()); } catch (Exception ignored) {}
                    tick.postDelayed(this, 500);
                }
            }
        });
    }

    void externalPlay(Smb.Entry e) {
        bg(() -> {
            try {
                String proxy = ProxyServer.get().register(smb, e.url, e.name);
                onUi(() -> {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(Uri.parse(proxy), ProxyServer.mime(e.name));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivity(Intent.createChooser(i, "Play with")); }
                    catch (Exception ex) { toast("No external player found."); }
                });
            } catch (Exception ex) { onUi(() -> toast(friendly(ex))); }
        });
    }

    void showPhoto(Smb.Entry e) {
        root.removeAllViews();
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
        root.addView(frame);
        bg(() -> {
            Bitmap b = smbBitmap(e.url, 2048);
            onUi(() -> { if (b != null) img.setImageBitmap(b); else toast("Couldn't load photo."); });
        });
        img.setOnClickListener(v -> { showBrowse(); applyFilter(); });
    }

    /** Resume position is metadata: saved in the sidecar JSON beside the content. */
    void saveResume(Smb.Entry e, long posMs) {
        if (e == null) return;
        e.resumeMs = posMs;
        if (!store.saveToShare() || smb == null) return;
        final Smb s = smb;
        bg(() -> { if (!ShareMeta.save(s, e)) warnReadOnlyOnce(); });
    }

    void stopPlayback() {
        try {
            if (exoPlayer != null) {
                if (playingEntry != null) saveResume(playingEntry, exoPlayer.getCurrentPosition());
                exoPlayer.release();
                exoPlayer = null;
                videoView = null;
            }
        } catch (Exception ignored) {}
        try {
            if (audioPlayer != null) {
                if (playingEntry != null) saveResume(playingEntry, audioPlayer.getCurrentPosition());
                audioPlayer.release();
                audioPlayer = null;
            }
        } catch (Exception ignored) {}
        playingEntry = null;
    }

    @Override protected void onPause() {
        super.onPause();
        try {
            if (exoPlayer != null && playingEntry != null) saveResume(playingEntry, exoPlayer.getCurrentPosition());
            if (audioPlayer != null && playingEntry != null) saveResume(playingEntry, audioPlayer.getCurrentPosition());
        } catch (Exception ignored) {}
    }

    // ---------- settings / pin / update ----------
    void askPin(Runnable ok) {
        EditText pin = field("Adult PIN", "", true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("Enter PIN").setView(pin)
                .setPositiveButton("Unlock", (d, w) -> {
                    if (pin.getText().toString().equals(store.adultPin())) { adultUnlocked = true; ok.run(); }
                    else toast("Wrong PIN.");
                }).setNegativeButton("Cancel", null).show();
    }

    void showSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(16), dp(20), dp(16));
        scroll.addView(col);
        col.addView(label("Settings", 22, TEXT, true));

        CheckBox meta = new CheckBox(this);
        meta.setText("Fetch metadata & posters from internet");
        meta.setTextColor(TEXT); meta.setChecked(store.metadataEnabled());
        col.addView(meta);
        CheckBox saveShare = new CheckBox(this);
        saveShare.setText("Save metadata & promo images beside content on the SMB share");
        saveShare.setTextColor(TEXT); saveShare.setChecked(store.saveToShare());
        col.addView(saveShare);
        col.addView(label("All promotional content — posters, backdrops, banners, logos, "
                + "screenshots, cast photos, studio logos, album art, metadata and resume — "
                + "is downloaded into the existing folder of the content on the share (Atlas Media never "
                + "creates folders on your share) and loaded from there — "
                + "not cached on this device. Off = this session only.", 13, MUTED, false));
        CheckBox adult = new CheckBox(this);
        adult.setText("Adult library (metadata/posters)");
        adult.setTextColor(TEXT); adult.setChecked(store.adultEnabled());
        col.addView(adult);
        EditText pin = field("Adult PIN (blank = none)", "", true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        col.addView(pin);

        col.addView(label("Sort", 15, TEXT, true));
        String[] sorts = {"Name", "Newest", "Year", "Size"};
        LinearLayout sortRow = new LinearLayout(this);
        for (String s : sorts) {
            Button b = btn(s, s.equals(store.sort()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(6);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> { store.setSort(s); sortEntries(entries); applyFilter(); toast("Sort: " + s); });
            sortRow.addView(b);
        }
        col.addView(sortRow);

        col.addView(label("Optional API keys (movies/TV/adult work without them)", 15, TEXT, true));
        col.addView(label("Login persists: you stay logged in until you tap Log out.", 13, MUTED, false));
        Meta.Keys k = store.keys();
        EditText tmdb = field("TMDB API key (optional)", k.tmdb, true);
        EditText omdb = field("OMDb API key (optional)", k.omdb, true);
        EditText tpdb = field("ThePornDB API key (adult metadata, optional)", k.theporndb, true);
        EditText stashdb = field("StashDB API key (adult metadata, optional)", k.stashdb, true);
        col.addView(tmdb); col.addView(omdb);
        addAdultKeyFields(col, tpdb, stashdb);

        Button clear = btn("Clear device cache (share metadata is kept)", false);
        clear.setOnClickListener(v -> bg(() -> {
            File[] files = getCacheDir().listFiles();
            if (files != null) for (File f : files) f.delete();
            posters.evictAll();
            onUi(() -> { toast("Device cache cleared. Metadata on the share was kept."); applyFilter(); });
        }));
        col.addView(clear);
        Button forget = btn("Forget saved shares", false);
        forget.setOnClickListener(v -> { store.forgetShares(); toast("Saved shares forgotten."); });
        col.addView(forget);
        Button update = btn("Check for updates", false);
        update.setOnClickListener(v -> checkUpdate(true));
        col.addView(update);
        TextView foot = label("Atlas Media v" + VERSION + " · buymeacoffee.com/Superdrizzle", 13, MUTED, false);
        foot.setPadding(0, dp(16), 0, 0);
        col.addView(foot);

        new AlertDialog.Builder(this).setView(scroll)
                .setPositiveButton("Save", (d, w) -> {
                    store.setMetadataEnabled(meta.isChecked());
                    store.setSaveToShare(saveShare.isChecked());
                    store.setAdultEnabled(adult.isChecked());
                    if (!pin.getText().toString().isEmpty()) store.setAdultPin(pin.getText().toString());
                    Meta.Keys nk = new Meta.Keys();
                    nk.tmdb = tmdb.getText().toString().trim();
                    nk.omdb = omdb.getText().toString().trim();
                    nk.theporndb = tpdb.getText().toString().trim();
                    nk.stashdb = stashdb.getText().toString().trim();
                    store.setKeys(nk);
                    if (smb != null) { showBrowse(); loadFolder(); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    void checkUpdate(boolean loud) {
        bg(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/Superdrizzle/atlas-media/releases/latest").openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", "AtlasMedia/" + VERSION);
                if (c.getResponseCode() != 200) { if (loud) onUi(() -> toast("No release found yet.")); return; }
                StringBuilder sb = new StringBuilder();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                }
                JSONObject o = new JSONObject(sb.toString());
                String tag = o.optString("tag_name", "").replace("v", "");
                String page = o.optString("html_url", "https://github.com/Superdrizzle/atlas-media/releases");
                if (!tag.isEmpty() && compareVersion(tag, VERSION) > 0) {
                    onUi(() -> new AlertDialog.Builder(this)
                            .setTitle("Update available: v" + tag)
                            .setMessage("Atlas Media v" + tag + " is out (you have v" + VERSION + ").")
                            .setPositiveButton("Download", (d, w) ->
                                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page))))
                            .setNegativeButton("Later", null).show());
                } else if (loud) onUi(() -> toast("You're on the latest version."));
            } catch (Exception e) {
                if (loud) onUi(() -> toast("Update check failed."));
            }
        });
    }

    static int compareVersion(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? parseInt(pa[i]) : 0;
            int y = i < pb.length ? parseInt(pb[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }
    static int parseInt(String s) { try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (Exception e) { return 0; } }
}
