package com.technocollider.collidertalk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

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
    private TextView dmChatLog;
    private EditText dmChatInput;
    private ScrollView dmChatScroll;
    private TextView dmBanner;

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

        store = new ServerStore(this);
        settings = new SettingsStore(this);
        DefaultSettings.installIfNeeded(this, store, settings);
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
        dmChatLog = findViewById(R.id.dmChatLog);
        dmChatInput = findViewById(R.id.dmChatInput);
        dmChatScroll = findViewById(R.id.dmChatScroll);
        dmBanner = findViewById(R.id.dmBanner);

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
        List<MonitorManager.OnlineUser> users = monitors.users();
        if (users.isEmpty()) {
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
        for (MonitorManager.OnlineUser u : users) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setClickable(true);

            TextView name = new TextView(this);
            name.setText(u.displayName);
            name.setTextColor(0xFFE0E0E0);
            name.setTextSize(15);
            name.setTypeface(null, Typeface.BOLD);
            card.addView(name);

            TextView sub = new TextView(this);
            String line = "@" + u.username + "  \u2022  " + u.monitorName;
            if (!TextUtils.isEmpty(u.channel)) {
                line += "  \u2022  #" + u.channel;
            }
            sub.setText(line);
            sub.setTextColor(0xFF888888);
            sub.setTextSize(12);
            card.addView(sub);

            card.setOnClickListener(v -> openDmChat(u.monitorId, u.monitorName, u.username,
                    u.displayName));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            dmUserList.addView(card, lp);
        }
    }

    private void addHintView(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF9E9E9E);
        tv.setTextSize(14);
        tv.setLineSpacing(dp(4), 1f);
        tv.setPadding(dp(4), dp(16), dp(4), dp(16));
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
        if (dmChatLog == null || activeUsername == null) {
            return;
        }
        dmChatTitle.setText(activeDisplayName);
        boolean online = monitors.findUser(activeMonitorId, activeUsername) != null;
        dmChatSub.setText("@" + activeUsername + "  \u2022  " + activeMonitorName
                + (online ? "  \u2022  online" : "  \u2022  offline"));
        StringBuilder sb = new StringBuilder();
        List<MonitorStore.DmMessage> messages =
                monitorStore.loadConversation(activeMonitorId, activeUsername);
        if (messages.isEmpty()) {
            sb.append("No messages yet. Say hello!");
        } else {
            for (MonitorStore.DmMessage d : messages) {
                sb.append(d.me ? "You: " : (d.sender == null ? "" : d.sender) + ": ");
                sb.append(d.message == null ? "" : d.message).append('\n');
            }
        }
        dmChatLog.setText(sb.toString());
        dmChatScroll.post(() -> dmChatScroll.fullScroll(View.FOCUS_DOWN));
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
            appendDmLocal("[Monitor is not connected. Message not sent.]");
            return;
        }
        boolean ok = monitors.sendDm(activeMonitorId, u.userId, activeUsername, text);
        if (!ok) {
            appendDmLocal("[Could not send message. The monitor is not connected.]");
            return;
        }
        dmChatInput.setText("");
        refreshDmChat();
    }

    private void appendDmLocal(String line) {
        String current = dmChatLog.getText().toString();
        dmChatLog.setText(current + (current.isEmpty() ? "" : "\n") + line);
        dmChatScroll.post(() -> dmChatScroll.fullScroll(View.FOCUS_DOWN));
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

            card.findViewById(R.id.cardConnect).setOnClickListener(v -> connect(s));
            card.findViewById(R.id.cardEdit).setOnClickListener(v ->
                    AddServerDialog.show(this, s, entry -> {
                        store.update(entry);
                        refreshServers();
                    }));
            card.findViewById(R.id.cardDelete).setOnClickListener(v -> confirmDelete(s));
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
