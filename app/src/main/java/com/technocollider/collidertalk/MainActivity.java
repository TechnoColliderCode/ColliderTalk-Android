package com.technocollider.collidertalk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Main screen: Saved Servers list with GalCoy-style cards,
 * and a 3-button bottom bar (Direct Messages, Server List, Settings).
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF0D0D0D);
        setContentView(R.layout.activity_main);

        store = new ServerStore(this);
        settings = new SettingsStore(this);
        DefaultSettings.installIfNeeded(this, store, settings);
        settingsContent = findViewById(R.id.settingsContent);
        settingsUi = new SettingsUi(this, settingsContent, settings);
        serverCards = findViewById(R.id.serverCards);
        serversPage = findViewById(R.id.serversPage);
        dmPage = findViewById(R.id.dmPage);
        settingsPage = findViewById(R.id.settingsPage);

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

        showTab(1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshServers();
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
        }
    }

    @Override
    public void onBackPressed() {
        if (settingsPage != null && settingsPage.getVisibility() == View.VISIBLE
                && settingsUi != null && !settingsUi.isAtRoot()) {
            settingsUi.showRoot();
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
