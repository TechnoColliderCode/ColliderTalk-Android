package com.technocollider.collidertalk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Main screen: Saved Servers list with GalCoy-style cards,
 * and a 3-button bottom bar (Direct Messages, Server List, Settings).
 */
public class MainActivity extends Activity {

    private static final int REQ_IMPORT = 2001;

    private ServerStore store;
    private SettingsStore settings;
    private LinearLayout settingsContent;
    private TextView importStatus;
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
        settingsContent = findViewById(R.id.settingsContent);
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
            buildSettingsUi();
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

    // ---- Settings page ----

    private interface BoolSetter {
        void set(boolean value);
    }

    private void buildSettingsUi() {
        if (settingsContent == null) {
            return;
        }
        settingsContent.removeAllViews();
        importStatus = null;

        addHint("Display name (used as your nickname on servers)");
        final EditText nameInput = new EditText(this);
        nameInput.setText(settings.displayName);
        nameInput.setHint("Display name");
        nameInput.setSingleLine(true);
        nameInput.setTextColor(0xFFE0E0E0);
        nameInput.setHintTextColor(0xFF888888);
        nameInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                settings.displayName = s.toString().trim();
                settings.save();
            }
        });
        settingsContent.addView(nameInput);

        addSection("Connection");
        addSwitch("Auto-join a channel after login", settings.autoJoinChannel, v -> {
            settings.autoJoinChannel = v;
            settings.save();
        });
        addSwitch("Reconnect when connection is lost", settings.reconnect, v -> {
            settings.reconnect = v;
            settings.save();
        });

        addSection("Audio");
        addSwitch("Microphone on when joining a channel", settings.micEnabled, v -> {
            settings.micEnabled = v;
            settings.save();
        });
        addSwitch("Start deafened", settings.deafen, v -> {
            settings.deafen = v;
            settings.save();
        });
        addSeek("Output volume", 100, settings.outputVolume, "%", p -> {
            settings.outputVolume = p;
            settings.save();
        });
        addSeek("Input gain", 200, Math.round(settings.inputGain * 100), "%", p -> {
            settings.inputGain = p / 100f;
            settings.save();
        });
        addSwitch("Voice activation (instead of push to talk)", settings.voiceActivation, v -> {
            settings.voiceActivation = v;
            settings.save();
        });
        addSeek("Voice activation level", 100, Math.round(settings.voiceActivationLevel * 100),
                "%", p -> {
                    settings.voiceActivationLevel = p / 100f;
                    settings.save();
                });
        addSwitch("Echo cancellation", settings.echoCancellation, v -> {
            settings.echoCancellation = v;
            settings.save();
        });
        addSwitch("Automatic gain control (AGC)", settings.agc, v -> {
            settings.agc = v;
            settings.save();
        });
        addSwitch("Noise suppression (denoise)", settings.denoise, v -> {
            settings.denoise = v;
            settings.save();
        });
        addHint("Muted users from Windows: " + settings.mutedVoice.size());

        addSection("Import from Windows");
        addHint("Pick ColliderTalk-Import.json, or pick the Windows servers.json and "
                + "settings.json files. This copies your servers, display name, audio "
                + "settings and muted users into this app.");
        TextView importBtn = new TextView(this);
        importBtn.setText("Import Windows settings");
        importBtn.setBackgroundResource(R.drawable.bg_galcoy_green);
        importBtn.setTextColor(0xFFFFFFFF);
        importBtn.setTextSize(14);
        importBtn.setTypeface(null, Typeface.BOLD);
        importBtn.setGravity(Gravity.CENTER);
        importBtn.setClickable(true);
        importBtn.setFocusable(true);
        int padV = dp(12);
        importBtn.setPadding(dp(12), padV, dp(12), padV);
        importBtn.setOnClickListener(v -> startImport());
        settingsContent.addView(importBtn);

        importStatus = new TextView(this);
        importStatus.setTextColor(0xFF4ADE80);
        importStatus.setTextSize(13);
        importStatus.setPadding(0, dp(10), 0, 0);
        settingsContent.addView(importStatus);
    }

    private void addSection(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(0xFF4ADE80);
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(18), 0, dp(6));
        settingsContent.addView(tv);
    }

    private void addHint(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF9E9E9E);
        tv.setTextSize(13);
        tv.setPadding(0, dp(4), 0, dp(6));
        settingsContent.addView(tv);
    }

    private void addSwitch(String label, boolean value, BoolSetter setter) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(0xFFE0E0E0);
        sw.setTextSize(14);
        sw.setChecked(value);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setOnCheckedChangeListener((b, checked) -> setter.set(checked));
        settingsContent.addView(sw);
    }

    private void addSeek(String title, int max, int value, String unit, IntConsumer onChange) {
        final TextView label = new TextView(this);
        label.setText(title + ": " + value + unit);
        label.setTextColor(0xFFE0E0E0);
        label.setTextSize(14);
        label.setPadding(0, dp(8), 0, 0);
        final SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                label.setText(title + ": " + progress + unit);
                if (fromUser) {
                    onChange.accept(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        settingsContent.addView(label);
        settingsContent.addView(bar);
    }

    private void startImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                uris.add(clip.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        int added = 0;
        int updated = 0;
        boolean settingsApplied = false;
        String error = "";
        for (Uri uri : uris) {
            try {
                SettingsImport.Result r = SettingsImport.applyText(store, settings, readUri(uri));
                if (!r.ok) {
                    error = r.error;
                    continue;
                }
                added += r.serversAdded;
                updated += r.serversUpdated;
                settingsApplied |= r.settingsApplied;
            } catch (Exception e) {
                error = "Could not read file: " + e.getMessage();
            }
        }
        buildSettingsUi();
        String msg;
        if (added == 0 && updated == 0 && !settingsApplied) {
            msg = TextUtils.isEmpty(error) ? "Nothing imported." : error;
            importStatus.setTextColor(0xFFEA4335);
        } else {
            msg = "Imported: " + added + " new server(s), " + updated + " updated"
                    + (settingsApplied ? ", settings copied." : ".");
            importStatus.setTextColor(0xFF4ADE80);
        }
        importStatus.setText(msg);
        refreshServers();
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private String readUri(Uri uri) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream in = getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
