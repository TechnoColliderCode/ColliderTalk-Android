package com.technocollider.collidertalk;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Main screen: ColliderTalk title bar, Saved Servers list, Direct Messages (TTCom users
 * through monitors) and the 3-button bottom bar (Direct Messages, Server List, Settings).
 */
public class MainActivity extends Activity {

    private ServerStore store;
    private SettingsStore settings;
    private SettingsUi settingsUi;
    private LinearLayout settingsContent;
    private LinearLayout serverCards;
    private View serversPage;
    private View dmPage;
    private View settingsPage;
    private View dmListPage;
    private View dmChatPage;
    private LinearLayout dmUserList;
    private TextView dmChatTitle;
    private TextView dmChatSub;
    private ImageView dmChatAvatar;
    private LinearLayout dmChatMessages;
    private EditText dmChatInput;
    private ScrollView dmChatScroll;
    private TextView dmBanner;
    private EditText dmSearch;
    private LinearLayout dmFilterRow;
    private int dmFilter = 0;
    private String dmQuery = "";
    private final Map<String, Bitmap> avatarCache = new HashMap<>();

    private LinearLayout tabDms;
    private LinearLayout tabServers;
    private LinearLayout tabSettings;
    private View pillDms;
    private View pillServers;
    private View pillSettings;
    private ImageView iconDms;
    private ImageView iconServers;
    private ImageView iconSettings;
    private TextView labelDms;
    private TextView labelServers;
    private TextView labelSettings;

    private MonitorManager monitors;
    private MonitorStore monitorStore;
    private String activeMonitorId = null;
    private String activeMonitorName = "";
    private String activeUsername = null;
    private String activeDisplayName = "";
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final MonitorManager.Listener monitorListener = new MonitorManager.Listener() {
        @Override
        public void onMonitorsChanged() {
            if (dmPage != null && dmPage.getVisibility() == View.VISIBLE) {
                if (activeUsername == null) {
                    refreshDmList();
                } else {
                    refreshDmChat();
                }
            }
        }

        @Override
        public void onMonitorDm(String monitorId, String monitorName, String username,
                                String displayName, String text) {
            boolean sameChat = activeUsername != null
                    && activeMonitorId != null && activeMonitorId.equals(monitorId)
                    && activeUsername.equalsIgnoreCase(username);
            if (sameChat) {
                refreshDmChat();
                return;
            }
            if (settings.monitorDmNotifications) {
                showDmBanner(monitorId, monitorName, username, displayName, text);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF0D0D0D);
        setContentView(R.layout.activity_main);
        applySystemBarInsets(findViewById(R.id.mainRoot));

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9001);
        }

        store = new ServerStore(this);
        settings = new SettingsStore(this);
        settingsContent = findViewById(R.id.settingsContent);
        settingsUi = new SettingsUi(this, settingsContent, settings);
        serverCards = findViewById(R.id.serverCards);
        serversPage = findViewById(R.id.serversPage);
        dmPage = findViewById(R.id.dmPage);
        settingsPage = findViewById(R.id.settingsPage);
        dmListPage = findViewById(R.id.dmListPage);
        dmChatPage = findViewById(R.id.dmChatPage);
        dmUserList = findViewById(R.id.dmUserList);
        dmChatTitle = findViewById(R.id.dmChatTitle);
        dmChatSub = findViewById(R.id.dmChatSub);
        dmChatAvatar = findViewById(R.id.dmChatAvatar);
        dmChatMessages = findViewById(R.id.dmChatMessages);
        dmChatInput = findViewById(R.id.dmChatInput);
        dmChatScroll = findViewById(R.id.dmChatScroll);
        dmBanner = findViewById(R.id.dmBanner);
        dmSearch = findViewById(R.id.dmSearch);
        dmFilterRow = findViewById(R.id.dmFilterRow);
        buildDmFilters();
        dmSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                dmQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                if (dmPage != null && dmPage.getVisibility() == View.VISIBLE
                        && activeUsername == null) {
                    refreshDmList();
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        tabDms = findViewById(R.id.tabDms);
        tabServers = findViewById(R.id.tabServers);
        tabSettings = findViewById(R.id.tabSettings);
        pillDms = findViewById(R.id.pillDms);
        pillServers = findViewById(R.id.pillServers);
        pillSettings = findViewById(R.id.pillSettings);
        iconDms = findViewById(R.id.iconDms);
        iconServers = findViewById(R.id.iconServers);
        iconSettings = findViewById(R.id.iconSettings);
        labelDms = findViewById(R.id.labelDms);
        labelServers = findViewById(R.id.labelServers);
        labelSettings = findViewById(R.id.labelSettings);

        tabDms.setOnClickListener(v -> showTab(0));
        tabServers.setOnClickListener(v -> showTab(1));
        tabSettings.setOnClickListener(v -> showTab(2));

        findViewById(R.id.addServerButton).setOnClickListener(v ->
                AddServerDialog.show(this, null, entry -> {
                    store.add(entry);
                    refreshServers();
                }));

        dmChatPage.findViewById(R.id.dmChatBack).setOnClickListener(v -> closeDmChat());
        dmChatPage.findViewById(R.id.dmChatSend).setOnClickListener(v -> sendDm());
        dmChatInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendDm();
                return true;
            }
            return false;
        });
        dmBanner.setOnClickListener(v -> {
            dmBanner.setVisibility(View.GONE);
            if (activeUsername != null) {
                refreshDmChat();
            }
        });

        monitors = MonitorManager.get(this);
        monitorStore = monitors.store();
        monitors.addListener(monitorListener);
        monitors.autoStart();

        showTab(1);
        checkTeamTalkApp();
    }

    private static final int REQ_TT_FILE = 9201;
    private static final String TT_TRANSFER_PREFS = "collidertalk_tt_transfer";

    private boolean isTeamTalkAppInstalled() {
        try {
            getPackageManager().getPackageInfo("dk.bearware.gui", 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Asks once if the user wants to move servers from the TeamTalk app. */
    private void checkTeamTalkApp() {
        android.content.SharedPreferences prefs =
                getSharedPreferences(TT_TRANSFER_PREFS, MODE_PRIVATE);
        if (prefs.getBoolean("asked", false)) {
            return;
        }
        if (!isTeamTalkAppInstalled()) {
            return;
        }
        prefs.edit().putBoolean("asked", true).apply();
        showTeamTalkTransfer();
    }

    /** Shows the TeamTalk server transfer steps and a file picker button. */
    public void showTeamTalkTransfer() {
        new AlertDialog.Builder(this)
                .setTitle("TeamTalk app found")
                .setMessage("Do you want to move your TeamTalk servers to ColliderTalk?\n\n"
                        + "1. Open TeamTalk.\n"
                        + "2. On the Server List, tap the menu (3 dots).\n"
                        + "3. Tap Export server list. TeamTalk saves tt5servers.tt in Downloads.\n"
                        + "4. Come back here and tap Choose file.")
                .setPositiveButton("Choose file", (d, w) -> pickTtFile())
                .setNegativeButton("Not now", null)
                .show();
    }

    private void pickTtFile() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    i.putExtra("android.provider.extra.INITIAL_URI",
                            android.net.Uri.parse(
                                    "content://com.android.providers.downloads.documents/root/downloads"));
                } catch (Throwable ignored) {
                }
            }
            startActivityForResult(i, REQ_TT_FILE);
        } catch (Throwable t) {
            Toast.makeText(this, "File picker failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshServers();
        if (dmPage.getVisibility() == View.VISIBLE) {
            refreshDmPage();
        }
    }

    @Override
    protected void onDestroy() {
        if (monitors != null) {
            monitors.removeListener(monitorListener);
        }
        if (settingsUi != null) {
            settingsUi.detach();
        }
        super.onDestroy();
    }

    private void applySystemBarInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.ime());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(0, top, 0, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void showTab(int index) {
        serversPage.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        dmPage.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(index == 2 ? View.VISIBLE : View.GONE);

        styleTab(pillDms, iconDms, labelDms, index == 0);
        styleTab(pillServers, iconServers, labelServers, index == 1);
        styleTab(pillSettings, iconSettings, labelSettings, index == 2);
        tabDms.setSelected(index == 0);
        tabServers.setSelected(index == 1);
        tabSettings.setSelected(index == 2);

        if (index == 1) {
            refreshServers();
        } else if (index == 2) {
            settingsUi.showRoot();
        } else {
            refreshDmPage();
        }
    }

    @Override
    public void onBackPressed() {
        if (settingsPage != null && settingsPage.getVisibility() == View.VISIBLE
                && settingsUi != null && !settingsUi.isAtRoot()) {
            settingsUi.showRoot();
            return;
        }
        if (dmPage != null && dmPage.getVisibility() == View.VISIBLE && activeUsername != null) {
            closeDmChat();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_TT_FILE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                TtFileImporter.Result r = TtFileImporter.importUri(this, data.getData(), store);
                refreshServers();
                if (r.added == 0 && r.updated == 0) {
                    new AlertDialog.Builder(this)
                            .setTitle("Transfer from TeamTalk")
                            .setMessage(r.error.isEmpty()
                                    ? "No servers were found in this file." : r.error)
                            .setPositiveButton("OK", null)
                            .show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("Transfer complete")
                            .setMessage("Added " + r.added + " servers. Updated "
                                    + r.updated + " servers.")
                            .setPositiveButton("OK", null)
                            .show();
                }
            }
            return;
        }
        if (settingsUi != null) {
            settingsUi.onActivityResult(requestCode, resultCode, data);
        }
    }

    private void styleTab(View pill, ImageView icon, TextView label, boolean selected) {
        if (selected) {
            pill.setBackgroundResource(R.drawable.bg_nav_pill);
            icon.setColorFilter(0xFF4ADE80);
            label.setTextColor(0xFFFFFFFF);
            label.setTypeface(null, Typeface.BOLD);
        } else {
            pill.setBackgroundResource(0);
            icon.setColorFilter(0xFF9E9E9E);
            label.setTextColor(0xFF9E9E9E);
            label.setTypeface(null, Typeface.NORMAL);
        }
    }

    // ---- Direct Messages (TTCom users through monitors) ----

    private void refreshDmPage() {
        if (dmListPage == null) {
            return;
        }
        if (activeUsername == null) {
            dmListPage.setVisibility(View.VISIBLE);
            dmChatPage.setVisibility(View.GONE);
            refreshDmList();
        } else {
            dmListPage.setVisibility(View.GONE);
            dmChatPage.setVisibility(View.VISIBLE);
            refreshDmChat();
        }
    }

    private void refreshDmList() {
        if (dmUserList == null) {
            return;
        }
        dmUserList.removeAllViews();
        List<MonitorManager.OnlineUser> online = monitors.users();
        List<MonitorStore.Conversation> convs = monitorStore.conversations();
        if (online.isEmpty() && convs.isEmpty()) {
            boolean anyRunning = false;
            for (MonitorStore.Monitor m : monitorStore.load()) {
                if (monitors.isRunning(m.id)) {
                    anyRunning = true;
                    break;
                }
            }
            String message = anyRunning
                    ? "No TTCom users online.\nUsers appear here when they log in to your monitored servers."
                    : "No monitors connected.\nStart a monitor in Settings > Monitor to see TTCom users.";
            addHintView(dmUserList, message);
            return;
        }
        Map<String, MonitorManager.OnlineUser> onlineByKey = new HashMap<>();
        for (MonitorManager.OnlineUser u : online) {
            onlineByKey.put(MonitorStore.contactKey(u.monitorId, u.username), u);
        }
        Set<String> shown = new HashSet<>();
        boolean added = false;
        for (MonitorStore.Conversation c : convs) {
            String key = MonitorStore.contactKey(c.monitorId, c.username);
            shown.add(key);
            MonitorManager.OnlineUser u = onlineByKey.get(key);
            if (dmFilter == 1 && u == null) {
                continue;
            }
            MonitorStore.Monitor mon = monitorStore.get(c.monitorId);
            String monName = mon != null ? mon.title() : "";
            String name = u != null && !TextUtils.isEmpty(u.displayName)
                    ? u.displayName
                    : (!TextUtils.isEmpty(c.name) ? c.name : c.username);
            if (!matchesDmQuery(name, c.username, c.lastMessage)) {
                continue;
            }
            addChatRow(c.monitorId, monName, c.username, name,
                    c.lastMessage == null ? "" : c.lastMessage, c.lastMe,
                    formatChatTime(c.ts), u != null);
            added = true;
        }
        if (dmFilter != 2) {
            for (MonitorManager.OnlineUser u : online) {
                String key = MonitorStore.contactKey(u.monitorId, u.username);
                if (shown.contains(key)) {
                    continue;
                }
                if (!matchesDmQuery(u.displayName, u.username, "")) {
                    continue;
                }
                String preview = "Tap to chat  \u2022  " + u.monitorName;
                if (!TextUtils.isEmpty(u.channel)) {
                    preview += "  \u2022  #" + u.channel;
                }
                addChatRow(u.monitorId, u.monitorName, u.username, u.displayName,
                        preview, false, "", true);
                added = true;
            }
        }
        if (!added) {
            String message;
            if (!TextUtils.isEmpty(dmQuery)) {
                message = "No chats match your search.";
            } else if (dmFilter == 1) {
                message = "No TTCom users online.\nUsers appear here when they log in to your monitored servers.";
            } else if (dmFilter == 2) {
                message = "No chats yet.\nMessages you send or get appear here.";
            } else {
                message = "No chats to show.";
            }
            addHintView(dmUserList, message);
        }
    }

    private boolean matchesDmQuery(String name, String username, String message) {
        if (TextUtils.isEmpty(dmQuery)) {
            return true;
        }
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String u = username == null ? "" : username.toLowerCase(Locale.ROOT);
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        return n.contains(dmQuery) || u.contains(dmQuery) || m.contains(dmQuery);
    }

    private void buildDmFilters() {
        if (dmFilterRow == null) {
            return;
        }
        dmFilterRow.removeAllViews();
        String[] labels = {"All", "Online", "Chats"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(13);
            chip.setTypeface(null, idx == dmFilter ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(idx == dmFilter ? 0xFFD9FDD3 : 0xFFE9EDEF);
            chip.setBackgroundResource(idx == dmFilter
                    ? R.drawable.bg_wa_chip_selected : R.drawable.bg_wa_chip_outline);
            chip.setPadding(dp(16), dp(8), dp(16), dp(8));
            chip.setSelected(idx == dmFilter);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                dmFilter = idx;
                buildDmFilters();
                refreshDmList();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            dmFilterRow.addView(chip, lp);
        }
    }

    /** One WhatsApp-style chat row: round picture, name, last message under it, and time. */
    private void addChatRow(final String monitorId, final String monitorName,
                            final String username, final String displayName,
                            String message, boolean sentByMe, String time, boolean online) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_list_item);
        row.setClickable(true);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        ImageView avatar = new ImageView(this);
        applyAvatar(avatar, username, displayName, 52);
        row.addView(avatar, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(14);
        row.addView(col, clp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(TextUtils.isEmpty(displayName) ? username : displayName);
        name.setTextColor(0xFFE9EDEF);
        name.setTextSize(17);
        name.setTypeface(null, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(time)) {
            TextView timeTv = new TextView(this);
            timeTv.setText(time);
            timeTv.setTextColor(0xFF8696A0);
            timeTv.setTextSize(12);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            topRow.addView(timeTv, tlp);
        }
        col.addView(topRow);

        TextView sub = new TextView(this);
        sub.setText(previewText(sentByMe, message));
        sub.setTextColor(online ? 0xFF00A884 : 0xFF8696A0);
        sub.setTextSize(14);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(2), 0, 0);
        col.addView(sub);

        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        String rowDesc = (TextUtils.isEmpty(displayName) ? username : displayName)
                + (TextUtils.isEmpty(time) ? "" : ", " + time)
                + ", " + previewText(sentByMe, message)
                + (online ? ", online" : "");
        row.setContentDescription(rowDesc);
        row.setOnClickListener(v -> openDmChat(monitorId, monitorName, username, displayName));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dmUserList.addView(row, lp);
    }

    /** Adds blue double-check marks for sent messages, like WhatsApp. */
    private CharSequence previewText(boolean sentByMe, String message) {
        String msg = message == null ? "" : message;
        if (!sentByMe) {
            return msg;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder("\u2713\u2713 ");
        sb.setSpan(new ForegroundColorSpan(0xFF53BDEB), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(msg);
        return sb;
    }

    private final int[] avatarColors = {
            0xFF00A884, 0xFF3B82F6, 0xFF8B5CF6, 0xFFEC4899,
            0xFFF59E0B, 0xFFEF4444, 0xFF14B8A6, 0xFF6366F1,
    };

    private GradientDrawable avatarCircle(String name) {
        int h = name == null ? 0 : Math.abs(name.hashCode());
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(avatarColors[h % avatarColors.length]);
        return g;
    }

    private Bitmap avatarFor(String username) {
        if (TextUtils.isEmpty(username)) {
            return null;
        }
        String key = username.trim().toLowerCase(Locale.ROOT);
        if (avatarCache.containsKey(key)) {
            return avatarCache.get(key);
        }
        Bitmap bmp = null;
        try {
            File f = Avatars.avatarFile(this, username);
            if (f.exists()) {
                bmp = Avatars.decodeFile(f.getAbsolutePath());
            }
        } catch (Throwable ignored) {
        }
        avatarCache.put(key, bmp);
        return bmp;
    }

    /** Shows the saved profile picture, or a colored person icon like WhatsApp. */
    private void applyAvatar(ImageView view, String username, String displayName, int sizeDp) {
        int px = dp(sizeDp);
        Bitmap bmp = avatarFor(username);
        if (bmp != null) {
            view.setPadding(0, 0, 0, 0);
            view.setBackgroundResource(0);
            view.setImageDrawable(Avatars.circle(bmp, px));
        } else {
            String n = TextUtils.isEmpty(displayName) ? username : displayName;
            view.setImageResource(R.drawable.ic_person);
            view.setBackground(avatarCircle(n));
            int pad = Math.round(sizeDp * 0.24f * getResources().getDisplayMetrics().density);
            view.setPadding(pad, pad, pad, pad);
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
    }

    private static String initialOf(String name) {
        if (name == null) {
            return "#";
        }
        String t = name.trim();
        if (t.isEmpty()) {
            return "#";
        }
        return t.substring(0, 1).toUpperCase(Locale.getDefault());
    }

    private void addHintView(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF8696A0);
        tv.setTextSize(14);
        tv.setLineSpacing(dp(4), 1f);
        tv.setPadding(dp(8), dp(24), dp(8), dp(16));
        parent.addView(tv);
    }

    private void openDmChat(String monitorId, String monitorName, String username, String displayName) {
        activeMonitorId = monitorId;
        activeMonitorName = monitorName == null ? "" : monitorName;
        activeUsername = username == null ? "" : username;
        activeDisplayName = displayName == null ? activeUsername : displayName;
        dmBanner.setVisibility(View.GONE);
        refreshDmPage();
    }

    private void closeDmChat() {
        activeMonitorId = null;
        activeUsername = null;
        activeDisplayName = "";
        refreshDmPage();
    }

    private void refreshDmChat() {
        if (dmChatMessages == null || activeUsername == null) {
            return;
        }
        dmChatTitle.setText(activeDisplayName);
        boolean online = monitors.findUser(activeMonitorId, activeUsername) != null;
        dmChatSub.setText(online
                ? "online  \u2022  " + activeMonitorName
                : "@" + activeUsername + "  \u2022  " + activeMonitorName);
        applyAvatar(dmChatAvatar, activeUsername, activeDisplayName, 38);

        dmChatMessages.removeAllViews();
        List<MonitorStore.DmMessage> messages =
                monitorStore.loadConversation(activeMonitorId, activeUsername);
        if (messages.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("No messages yet.\nSay hello!");
            tv.setTextColor(0xFF8696A0);
            tv.setTextSize(14);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(24), dp(48), dp(24), dp(24));
            dmChatMessages.addView(tv);
        } else {
            long lastDay = 0;
            for (MonitorStore.DmMessage d : messages) {
                if (lastDay == 0 || !sameDay(lastDay, d.ts)) {
                    addDateChip(dayLabel(d.ts));
                    lastDay = d.ts;
                }
                addBubble(d);
            }
        }
        dmChatScroll.post(() -> dmChatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addDateChip(String label) {
        if (TextUtils.isEmpty(label)) {
            return;
        }
        FrameLayout row = new FrameLayout(this);
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextColor(0xFF8696A0);
        chip.setTextSize(11);
        chip.setBackgroundResource(R.drawable.bg_wa_chip);
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        row.addView(chip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        dmChatMessages.addView(row, lp);
    }

    private void addBubble(MonitorStore.DmMessage d) {
        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.78f);
        FrameLayout row = new FrameLayout(this);
        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setBackgroundResource(d.me ? R.drawable.bg_wa_bubble_out : R.drawable.bg_wa_bubble_in);
        bubble.setPadding(dp(10), dp(6), dp(10), dp(4));

        TextView msg = new TextView(this);
        msg.setText(d.message == null ? "" : d.message);
        msg.setTextColor(0xFFE9EDEF);
        msg.setTextSize(14);
        msg.setMaxWidth(maxW);
        bubble.addView(msg);

        TextView time = new TextView(this);
        time.setText(formatClock(d.ts));
        time.setTextColor(0xFF8696A0);
        time.setTextSize(10);
        time.setGravity(Gravity.END);
        time.setPadding(0, dp(2), 0, 0);
        bubble.addView(time);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                d.me ? Gravity.END : Gravity.START);
        row.addView(bubble, blp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(2);
        lp.bottomMargin = dp(2);
        dmChatMessages.addView(row, lp);
    }

    private static boolean sameDay(long a, long b) {
        Calendar ca = Calendar.getInstance();
        ca.setTimeInMillis(a);
        Calendar cb = Calendar.getInstance();
        cb.setTimeInMillis(b);
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
                && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
    }

    private String dayLabel(long ts) {
        if (ts <= 0) {
            return "";
        }
        long now = System.currentTimeMillis();
        if (sameDay(ts, now)) {
            return "Today";
        }
        if (sameDay(ts, now - 24L * 60 * 60 * 1000)) {
            return "Yesterday";
        }
        return new SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(new Date(ts));
    }

    private String formatChatTime(long ts) {
        if (ts <= 0) {
            return "";
        }
        long now = System.currentTimeMillis();
        if (sameDay(ts, now)) {
            return formatClock(ts);
        }
        if (sameDay(ts, now - 24L * 60 * 60 * 1000)) {
            return "Yesterday";
        }
        return new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(new Date(ts));
    }

    private static String formatClock(long ts) {
        if (ts <= 0) {
            return "";
        }
        return new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(ts));
    }

    private void sendDm() {
        if (activeUsername == null) {
            return;
        }
        String text = dmChatInput.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        MonitorManager.OnlineUser u = monitors.findUser(activeMonitorId, activeUsername);
        if (u == null) {
            Toast.makeText(this, "The monitor is not connected. Message not sent.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ok = monitors.sendDm(activeMonitorId, u.userId, activeUsername, text);
        if (!ok) {
            Toast.makeText(this, "Could not send the message. The monitor is not connected.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        dmChatInput.setText("");
        refreshDmChat();
    }

    private void showDmBanner(String monitorId, String monitorName, String username,
                              String displayName, String text) {
        // Remember the contact so a tap can open its chat after the banner is shown.
        final String showName = TextUtils.isEmpty(displayName) ? username : displayName;
        dmBanner.setText("Message from " + showName + " (" + monitorName + "): " + text
                + "\nTap to open the chat in Direct Messages.");
        dmBanner.setVisibility(View.VISIBLE);
        dmBanner.setOnClickListener(v -> {
            dmBanner.setVisibility(View.GONE);
            showTab(0);
            openDmChat(monitorId, monitorName, username, showName);
        });
    }

    // ---- Saved servers ----

    private void refreshServers() {
        if (serverCards == null) {
            return;
        }
        serverCards.removeAllViews();
        List<ServerStore.ServerEntry> list = store.load();
        if (list.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("No servers yet.\nTap + Add New Server to add your first TeamTalk5 server.");
            tv.setTextColor(0xFF9E9E9E);
            tv.setTextSize(14);
            tv.setGravity(Gravity.CENTER);
            int padH = dp(24);
            int padV = dp(40);
            tv.setPadding(padH, padV, padH, padV);
            serverCards.addView(tv);
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (ServerStore.ServerEntry s : list) {
            View card = inflater.inflate(R.layout.item_server_card, serverCards, false);
            String title = TextUtils.isEmpty(s.name) ? s.host : s.name;
            ((TextView) card.findViewById(R.id.cardName)).setText(title);
            ((TextView) card.findViewById(R.id.cardHost)).setText(s.host);
            String channel = TextUtils.isEmpty(s.channel) ? "/" : s.channel;
            ((TextView) card.findViewById(R.id.cardChannel)).setText("Channel: " + channel);

            View connectBtn = card.findViewById(R.id.cardConnect);
            connectBtn.setContentDescription("Connect to " + title);
            connectBtn.setOnClickListener(v -> connect(s));
            View editBtn = card.findViewById(R.id.cardEdit);
            editBtn.setContentDescription("Edit " + title);
            editBtn.setOnClickListener(v ->
                    AddServerDialog.show(this, s, entry -> {
                        store.update(entry);
                        refreshServers();
                    }));
            View deleteBtn = card.findViewById(R.id.cardDelete);
            deleteBtn.setContentDescription("Delete " + title);
            deleteBtn.setOnClickListener(v -> confirmDelete(s));
            serverCards.addView(card);
        }
    }

    private void connect(ServerStore.ServerEntry s) {
        store.touch(s.id);
        startActivity(ServerActivity.newIntent(this, s));
    }

    private void confirmDelete(ServerStore.ServerEntry s) {
        String title = TextUtils.isEmpty(s.name) ? s.host : s.name;
        new AlertDialog.Builder(this)
                .setTitle("Delete server")
                .setMessage("Delete " + title + " from your saved servers?")
                .setPositiveButton("Delete", (d, w) -> {
                    store.remove(s.id);
                    refreshServers();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
