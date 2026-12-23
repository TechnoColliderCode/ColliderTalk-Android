package com.technocollider.collidertalk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Vector;
import java.util.function.IntConsumer;

import dk.bearware.IntPtr;
import dk.bearware.SoundDevice;
import dk.bearware.TeamTalk5;

/**
 * The Settings tab pages, ported from the Windows ColliderTalk Settings page.
 * Same menu items: Preferences, Sound Configuration, Change Nickname, Change Status,
 * Notifications, Monitor, Media Bot, Shortcuts, Help, About.
 */
public class SettingsUi {

    public static final int REQ_PICK_IMAGE = 2001;
    public static final int REQ_PICK_SCHEME = 2002;

    private static final int ACCENT = 0xFF00D4AA;
    private static final int TEXT = 0xFFE0E0E0;
    private static final int DIM = 0xFF888888;
    private static final int RED = 0xFFEA4335;

    private static final String[] STATUS_LABELS = {"Available", "Away", "Busy", "Question"};
    private static final int[] STATUS_VALUES = {0, 1, 2, 4};

    private static final String[][] EVENT_ROWS = {
            {"Channel Messages", "channel_message", "channel_message"},
            {"Private Messages", "private_message", "private_message"},
            {"My Sent Messages", "message_self", "message_self"},
            {"Connected To Server", "login", "login"},
            {"Disconnected From Server", "logout", "logout"},
            {"Users Join", "user_joined", "join_channel"},
            {"Users Leave", "user_left", "leave_channel"},
            {"Connection Lost", "connection_lost", "connection_lost"},
            {"File List Changes", "file_update", "file_update"},
            {"File Transfer Complete", "file_transfer_complete", "file_tx_complete"},
            {"Question Status", "question_mode", "question_mode"},
            {"Voice Activation", "voice_activation", "voiceact_on"},
            {"Mute Or Unmute All", "mute_all", "mute_all"},
            {"Media Streaming", "media_stream", "stream_start"},
    };

    private static final String HELP_TEXT =
            "ColliderTalk is a TeamTalk5 client.\n\n"
                    + "Getting Started:\n"
                    + "1. Add a server from the Home screen\n"
                    + "2. Tap Connect to join\n"
                    + "3. Select a channel from the channel list\n"
                    + "4. Use the control bar to mute/unmute the microphone or to deafen\n\n"
                    + "Controls:\n"
                    + "- Mute (TX): Toggle microphone transmission\n"
                    + "- Deafen: Mute all audio locally and mute your microphone\n\n"
                    + "Chat:\n"
                    + "The Chat panel shows channel and private messages and has the message box.";

    private final MainActivity activity;
    private final LinearLayout container;
    private final SettingsStore settings;

    private boolean atRoot = true;

    // Profile picture preview
    private TextView profilePreview;

    // Sound Configuration state
    private static class Option {
        final String label;
        final int id;

        Option(String label, int id) {
            this.label = label;
            this.id = id;
        }
    }

    private final List<Option> inputOptions = new ArrayList<>();
    private final List<Option> outputOptions = new ArrayList<>();
    private int inputSel = 0;
    private int outputSel = 0;
    private TextView inputValueTv;
    private TextView outputValueTv;

    public SettingsUi(MainActivity activity, LinearLayout container, SettingsStore settings) {
        this.activity = activity;
        this.container = container;
        this.settings = settings;
    }

    public boolean isAtRoot() {
        return atRoot;
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    private void info(String title, String message) {
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show();
    }

    // ---- Root menu (Windows left nav list) ----

    public void showRoot() {
        atRoot = true;
        profilePreview = null;
        inputValueTv = null;
        outputValueTv = null;
        container.removeAllViews();

        String[][] items = {
                {"Preferences", "Profile picture"},
                {"Sound Configuration", "Microphone, speaker, voice activation, effects"},
                {"Change Nickname", "Set the name shown on servers"},
                {"Change Status", "Available, Away, Busy, Question"},
                {"Notifications", "Sound scheme, sound events, text-to-speech, picture sharing"},
                {"Monitor", "Built-in TTCom monitor"},
                {"Media Bot", "Built-in music bot"},
                {"Shortcuts", "Keyboard shortcuts for the Windows version"},
                {"Help", "How to use ColliderTalk"},
                {"About", "Version information"},
        };
        // Colored menu icons, like TeamTalk X settings.
        int[] iconRes = {
                R.drawable.ic_person,
                R.drawable.ic_set_volume,
                R.drawable.ic_set_edit,
                R.drawable.ic_set_status,
                R.drawable.ic_set_bell,
                R.drawable.ic_set_monitor,
                R.drawable.ic_set_music,
                R.drawable.ic_set_keyboard,
                R.drawable.ic_set_help,
                R.drawable.ic_set_info,
        };
        int[] iconColor = {
                0xFF4CAF50, 0xFF2196F3, 0xFFFF9800, 0xFF9C27B0, 0xFFF44336,
                0xFF00BCD4, 0xFFE91E63, 0xFF3F51B5, 0xFFFFC107, 0xFF009688,
        };
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_card);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            row.setClickable(true);

            ImageView icon = new ImageView(activity);
            icon.setImageResource(iconRes[i]);
            icon.setColorFilter(iconColor[i]);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), dp(26));
            ilp.rightMargin = dp(12);
            row.addView(icon, ilp);

            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView label = new TextView(activity);
            label.setText(items[i][0]);
            label.setTextColor(TEXT);
            label.setTextSize(15);
            col.addView(label);

            TextView sub = new TextView(activity);
            sub.setText(items[i][1]);
            sub.setTextColor(DIM);
            sub.setTextSize(12);
            col.addView(sub);

            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView arrow = new TextView(activity);
            arrow.setText("\u203A");
            arrow.setTextColor(DIM);
            arrow.setTextSize(22);
            row.addView(arrow);

            row.setOnClickListener(v -> openItem(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            container.addView(row, lp);
        }
    }

    private void openItem(int index) {
        switch (index) {
            case 0:
                showPreferences();
                break;
            case 1:
                showSoundConfig();
                break;
            case 2:
                showChangeNickname();
                break;
            case 3:
                showChangeStatus();
                break;
            case 4:
                showNotifications();
                break;
            case 5:
                showNotInBuild("Monitor",
                        "The built-in TTCom monitor is not in this Android build yet.");
                break;
            case 6:
                showNotInBuild("Media Bot",
                        "The built-in Media Bot (music bot) is not in this Android build yet.");
                break;
            case 7:
                showShortcuts();
                break;
            case 8:
                showHelp();
                break;
            case 9:
                showAbout();
                break;
            default:
                break;
        }
    }

    private LinearLayout subPage(String title) {
        atRoot = false;
        profilePreview = null;
        inputValueTv = null;
        outputValueTv = null;
        container.removeAllViews();

        TextView back = new TextView(activity);
        back.setText("\u2039  Back");
        back.setTextColor(ACCENT);
        back.setTextSize(14);
        back.setTypeface(null, Typeface.BOLD);
        back.setPadding(0, dp(4), 0, dp(4));
        back.setClickable(true);
        back.setOnClickListener(v -> showRoot());
        container.addView(back);

        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(ACCENT);
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, dp(8), 0, dp(6));
        container.addView(t);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        container.addView(body);
        return body;
    }

    private void addDesc(LinearLayout body, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(DIM);
        tv.setTextSize(12);
        tv.setPadding(0, 0, 0, dp(8));
        body.addView(tv);
    }

    private void addHint(LinearLayout body, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(DIM);
        tv.setTextSize(12);
        tv.setPadding(0, dp(6), 0, dp(6));
        body.addView(tv);
    }

    private Switch makeSwitch(String label, boolean value) {
        Switch sw = new Switch(activity);
        sw.setText(label);
        sw.setTextColor(TEXT);
        sw.setTextSize(13);
        sw.setChecked(value);
        sw.setPadding(0, dp(8), 0, dp(8));
        return sw;
    }

    private void addSwitch(LinearLayout body, String label, boolean value,
                           java.util.function.Consumer<Boolean> onChange) {
        Switch sw = makeSwitch(label, value);
        sw.setOnCheckedChangeListener((b, checked) -> onChange.accept(checked));
        body.addView(sw);
    }

    private void addSeek(LinearLayout body, String title, int min, int max, int value, String unit,
                         IntConsumer onChange) {
        final TextView label = new TextView(activity);
        label.setText(title + ": " + value + unit);
        label.setTextColor(TEXT);
        label.setTextSize(13);
        label.setPadding(0, dp(8), 0, 0);
        final SeekBar bar = new SeekBar(activity);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = progress + min;
                label.setText(title + ": " + v + unit);
                if (fromUser) {
                    onChange.accept(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        body.addView(label);
        body.addView(bar);
    }

    private Button addButton(LinearLayout body, String text, int bgRes, int textColor, Runnable onClick) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(13);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackgroundResource(bgRes);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        body.addView(b, lp);
        return b;
    }

    private EditText makeInput(String hint, String value, boolean multiLine) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setTextSize(13);
        e.setBackgroundResource(R.drawable.bg_input);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setInputType(multiLine
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                : InputType.TYPE_CLASS_TEXT);
        if (!multiLine) {
            e.setSingleLine(true);
        }
        return e;
    }

    /** Combo-box style selector. Opens a single choice dialog like a Windows combo box. */
    private void addSelectRow(LinearLayout body, String label, String[] options, int selected,
                              IntConsumer onPick) {
        final int[] current = {Math.max(0, Math.min(options.length - 1, selected))};
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_input);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView l = new TextView(activity);
        l.setText(label);
        l.setTextColor(DIM);
        l.setTextSize(13);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(activity);
        value.setText(options[current[0]]);
        value.setTextColor(ACCENT);
        value.setTextSize(13);
        value.setGravity(Gravity.END);
        row.addView(value);

        row.setClickable(true);
        row.setOnClickListener(v -> new AlertDialog.Builder(activity)
                .setTitle(label)
                .setSingleChoiceItems(options, current[0], (d, which) -> {
                    current[0] = which;
                    value.setText(options[which]);
                    d.dismiss();
                    onPick.accept(which);
                })
                .setNegativeButton("Cancel", null)
                .show());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        body.addView(row, lp);
    }

    // ---- 1. Preferences (Profile Picture) ----

    private void showPreferences() {
        LinearLayout body = subPage("Profile Picture");
        addDesc(body, "Your profile picture is shown as a circular avatar on your tiles and home screen badge.");

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        profilePreview = new TextView(activity);
        profilePreview.setGravity(Gravity.CENTER);
        profilePreview.setTextSize(36);
        profilePreview.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(96), dp(96));
        row.addView(profilePreview, plp);

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(16);
        row.addView(buttons, blp);

        Button choose = new Button(activity);
        choose.setText("Choose Picture");
        choose.setAllCaps(false);
        choose.setTextColor(0xFF000000);
        choose.setTextSize(13);
        choose.setTypeface(null, Typeface.BOLD);
        choose.setBackgroundResource(R.drawable.bg_btn_accent);
        choose.setPadding(dp(14), dp(8), dp(14), dp(8));
        choose.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            activity.startActivityForResult(i, REQ_PICK_IMAGE);
        });
        buttons.addView(choose);

        Button remove = new Button(activity);
        remove.setText("Remove");
        remove.setAllCaps(false);
        remove.setTextColor(0xFFFFFFFF);
        remove.setTextSize(13);
        remove.setTypeface(null, Typeface.BOLD);
        remove.setBackgroundResource(R.drawable.bg_btn_red);
        remove.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        remove.setOnClickListener(v -> {
            Avatars.removeProfile(activity);
            settings.profilePath = "";
            settings.save();
            updateProfilePreview();
        });
        buttons.addView(remove, rlp);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        body.addView(row, rowLp);

        addHint(body, "The picture is saved on this phone as a 256 x 256 image.");
        updateProfilePreview();
    }

    private void updateProfilePreview() {
        if (profilePreview == null) {
            return;
        }
        Bitmap bmp = Avatars.hasProfile(activity)
                ? Avatars.decodeFile(Avatars.profileFile(activity).getAbsolutePath())
                : null;
        if (bmp != null) {
            profilePreview.setText("");
            profilePreview.setBackground(Avatars.circle(bmp, dp(96)));
        } else {
            profilePreview.setText("?");
            profilePreview.setTextColor(ACCENT);
            profilePreview.setBackgroundResource(R.drawable.bg_avatar_idle);
        }
    }

    // ---- 2. Sound Configuration ----

    private void showSoundConfig() {
        LinearLayout body = subPage("Sound Configuration");
        loadSoundDevices();

        String[] inLabels = new String[inputOptions.size()];
        for (int i = 0; i < inputOptions.size(); i++) {
            inLabels[i] = inputOptions.get(i).label;
        }
        String[] outLabels = new String[outputOptions.size()];
        for (int i = 0; i < outputOptions.size(); i++) {
            outLabels[i] = outputOptions.get(i).label;
        }
        addSelectRow(body, "Input Device:", inLabels, inputSel, idx -> inputSel = idx);
        addSelectRow(body, "Output Device:", outLabels, outputSel, idx -> outputSel = idx);

        addButton(body, "Refresh Devices", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            int inBefore = inputSel;
            int outBefore = outputSel;
            loadSoundDevices();
            // keep the selected rows, only refresh the names
            // (re-open the page to list the new devices)
            showSoundConfig();
        });

        final Switch[] echo = new Switch[1];
        final Switch[] agc = new Switch[1];
        final Switch[] denoise = new Switch[1];
        echo[0] = makeSwitch("Enable Echo Cancellation", settings.echoCancellation);
        agc[0] = makeSwitch("Enable Automatic Gain Control", settings.agc);
        denoise[0] = makeSwitch("Enable Denoising", settings.denoise);
        body.addView(echo[0]);
        body.addView(agc[0]);
        body.addView(denoise[0]);

        final Switch[] va = new Switch[1];
        va[0] = makeSwitch("Enable Voice Activation (off by default)", settings.voiceActivation);
        body.addView(va[0]);

        final int[] vaLevel = {Math.max(1, Math.min(100, Math.round(settings.voiceActivationLevel * 100)))};
        addSeek(body, "Voice Activation Level", 1, 100, vaLevel[0], "%", v -> vaLevel[0] = v);

        final int[] effectIndex = {0};
        for (int i = 0; i < SettingsStore.VOICE_EFFECT_KEYS.length; i++) {
            if (SettingsStore.VOICE_EFFECT_KEYS[i].equals(settings.voiceEffect)) {
                effectIndex[0] = i;
                break;
            }
        }
        addSelectRow(body, "Voice Effect", SettingsStore.VOICE_EFFECT_LABELS, effectIndex[0], idx -> effectIndex[0] = idx);

        addButton(body, "Voice Effects and Echo / Reverb Settings...", R.drawable.bg_btn_tertiary, TEXT,
                this::showEchoReverbDialog);

        final Switch[] shareDesktop = new Switch[1];
        shareDesktop[0] = makeSwitch("Share Desktop Audio", settings.shareDesktopAudio);
        body.addView(shareDesktop[0]);

        final int[] desktopVol = {Math.max(0, Math.min(100, settings.desktopAudioVolume))};
        addSeek(body, "Desktop Audio Volume", 0, 100, desktopVol[0], "%", v -> desktopVol[0] = v);

        addButton(body, "Apply Sound Settings", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            int inId = inputOptions.get(inputSel).id;
            int outId = outputOptions.get(outputSel).id;
            if (inId == -1 || outId == -1) {
                info("Sound Settings", "A real microphone and speaker must be available before these settings can be applied.");
                return;
            }
            settings.inputDevice = inId;
            settings.outputDevice = outId;
            settings.echoCancellation = echo[0].isChecked();
            settings.agc = agc[0].isChecked();
            settings.denoise = denoise[0].isChecked();
            settings.voiceActivation = va[0].isChecked();
            settings.voiceActivationLevel = vaLevel[0] / 100.0f;
            settings.voiceEffect = SettingsStore.VOICE_EFFECT_KEYS[effectIndex[0]];
            settings.shareDesktopAudio = shareDesktop[0].isChecked();
            settings.desktopAudioVolume = desktopVol[0];
            settings.save();
            info("Sound Settings", "Microphone and speaker settings updated.");
        });

        // Language
        final String[] langKeys = {"en", "es"};
        final String[] langLabels = {"English", "Spanish"};
        final int[] langIndex = {"es".equals(settings.language) ? 1 : 0};
        addSelectRow(body, "Language", langLabels, langIndex[0], idx -> langIndex[0] = idx);
        addButton(body, "Apply Language", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            settings.language = langKeys[langIndex[0]];
            settings.save();
            info("Language", "Language saved: " + langLabels[langIndex[0]]
                    + ". Text translation is not in this Android build yet.");
        });
        addHint(body, "Microphone and speaker changes apply the next time you connect to a server.");
        addHint(body, "Voice effects, echo/reverb and desktop audio are Windows audio features. Their settings are saved here with the same values.");
    }

    private void loadSoundDevices() {
        inputOptions.clear();
        outputOptions.clear();
        List<Option> ins = new ArrayList<>();
        List<Option> outs = new ArrayList<>();
        int defIn = 0;
        int defOut = 0;
        try {
            TeamTalk5.loadLibrary();
            Vector<SoundDevice> devs = new Vector<>();
            TeamTalk5.getSoundDevices(devs);
            IntPtr di = new IntPtr();
            IntPtr dou = new IntPtr();
            try {
                if (TeamTalk5.getDefaultSoundDevices(di, dou)) {
                    defIn = di.value;
                    defOut = dou.value;
                }
            } catch (Throwable ignored) {
            }
            for (SoundDevice d : devs) {
                String name = (d.szDeviceName == null || d.szDeviceName.trim().isEmpty())
                        ? "Device " + d.nDeviceID : d.szDeviceName.trim();
                if (d.nMaxInputChannels > 0) {
                    ins.add(new Option(name, d.nDeviceID));
                }
                if (d.nMaxOutputChannels > 0) {
                    outs.add(new Option(name, d.nDeviceID));
                }
            }
        } catch (Throwable ignored) {
        }
        inputOptions.add(new Option("Use system default", defIn));
        inputOptions.addAll(ins);
        if (inputOptions.size() <= 1) {
            inputOptions.add(new Option("No input devices detected", -1));
        }
        outputOptions.add(new Option("Use system default", defOut));
        outputOptions.addAll(outs);
        if (outputOptions.size() <= 1) {
            outputOptions.add(new Option("No output devices detected", -1));
        }
        inputSel = findOption(inputOptions, settings.inputDevice);
        outputSel = findOption(outputOptions, settings.outputDevice);
    }

    private static int findOption(List<Option> options, int id) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).id == id) {
                return i;
            }
        }
        return 0;
    }

    private void showEchoReverbDialog() {
        LinearLayout ll = new LinearLayout(activity);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(20), dp(10), dp(20), dp(10));

        Switch echo = makeSwitch("Enable Echo", settings.voiceEchoEnabled);
        echo.setOnCheckedChangeListener((b, c) -> {
            settings.voiceEchoEnabled = c;
            settings.save();
        });
        ll.addView(echo);
        Switch reverb = makeSwitch("Enable Reverb", settings.voiceReverbEnabled);
        reverb.setOnCheckedChangeListener((b, c) -> {
            settings.voiceReverbEnabled = c;
            settings.save();
        });
        ll.addView(reverb);

        addSeek(ll, "Echo Level", 0, 100, settings.voiceEchoLevel, "%", v -> {
            settings.voiceEchoLevel = v;
            settings.save();
        });
        addSeek(ll, "Reverb Level", 0, 100, settings.voiceReverbLevel, "%", v -> {
            settings.voiceReverbLevel = v;
            settings.save();
        });
        addSeek(ll, "Room Size", 0, 100, settings.voiceReverbRoomSize, "%", v -> {
            settings.voiceReverbRoomSize = v;
            settings.save();
        });

        ScrollView sv = new ScrollView(activity);
        sv.addView(ll);
        new AlertDialog.Builder(activity)
                .setTitle("Echo & Reverb Settings")
                .setView(sv)
                .setPositiveButton("Close", null)
                .show();
    }

    // ---- 3. Change Nickname ----

    private void showChangeNickname() {
        LinearLayout body = subPage("Change Nickname");
        final TextView current = new TextView(activity);
        current.setText("Current: " + settings.displayName);
        current.setTextColor(DIM);
        current.setTextSize(12);
        current.setPadding(0, 0, 0, dp(8));
        body.addView(current);

        final EditText input = makeInput("New nickname", "", false);
        body.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addButton(body, "Change", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                return;
            }
            settings.displayName = name;
            settings.save();
            current.setText("Current: " + name);
            info("Nickname Changed", "Nickname changed to: " + name);
        });
        addHint(body, "The new nickname is used the next time you connect to a server.");
    }

    // ---- 4. Change Status ----

    private void showChangeStatus() {
        LinearLayout body = subPage("Change Status");
        addDesc(body, "Set your availability status.");

        final int[] statusIndex = {0};
        for (int i = 0; i < STATUS_VALUES.length; i++) {
            if (STATUS_VALUES[i] == settings.statusMode) {
                statusIndex[0] = i;
                break;
            }
        }
        addSelectRow(body, "Status", STATUS_LABELS, statusIndex[0], idx -> statusIndex[0] = idx);

        final EditText msg = makeInput("Status message (optional)", settings.statusMessage, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(8);
        body.addView(msg, mlp);

        addButton(body, "Update Status", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            settings.statusMode = STATUS_VALUES[statusIndex[0]];
            settings.statusMessage = msg.getText().toString().trim();
            settings.save();
            info("Status Updated", "Status set to: " + STATUS_LABELS[statusIndex[0]]);
        });
        addHint(body, "The new status is set the next time you connect to a server.");
    }

    private void showNotInBuild(String title, String text) {
        LinearLayout body = subPage(title);
        addDesc(body, text);
    }

    // ---- 5. Notifications ----

    private List<String> soundSchemes() {
        List<String> list = new ArrayList<>();
        list.add("bundled");
        File root = new File(activity.getFilesDir(), "sound_schemes");
        File[] dirs = root.listFiles();
        if (dirs != null) {
            for (File f : dirs) {
                if (f.isDirectory() && !f.getName().equals("bundled")) {
                    list.add(f.getName());
                }
            }
        }
        return list;
    }

    private void showNotifications() {
        LinearLayout body = subPage("Notifications");
        addDesc(body, "Choose a sound scheme, then decide which TeamTalk-style events should make noise.");

        final Switch[] dm = new Switch[1];
        dm[0] = makeSwitch("Notify me in the app when a monitor receives a direct message", settings.monitorDmNotifications);
        dm[0].setOnCheckedChangeListener((b, c) -> {
            settings.monitorDmNotifications = c;
            settings.save();
        });
        body.addView(dm[0]);
        addHint(body, "Off by default. When on, a banner appears in ColliderTalk when somebody sends a direct message to one of your monitors. Click the banner to open the chat. Monitors are not in this Android build yet.");

        List<String> schemes = soundSchemes();
        final String[] schemeArr = schemes.toArray(new String[0]);
        int schemeIndex = 0;
        for (int i = 0; i < schemeArr.length; i++) {
            if (schemeArr[i].equals(settings.soundScheme)) {
                schemeIndex = i;
                break;
            }
        }
        final int[] schemeSel = {schemeIndex};
        settings.soundScheme = schemeArr[schemeSel[0]];
        addSelectRow(body, "Sound Scheme", schemeArr, schemeIndex, idx -> {
            schemeSel[0] = idx;
            settings.soundScheme = schemeArr[idx];
            settings.save();
        });

        addButton(body, "Import Sound Scheme", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            activity.startActivityForResult(i, REQ_PICK_SCHEME);
        });
        addHint(body, "Pick a folder of TeamTalk sound files (WAV) to add it as a sound scheme.");

        boolean anyOn = false;
        for (String key : SettingsStore.SOUND_EVENT_KEYS) {
            if (settings.soundEvent(key)) {
                anyOn = true;
                break;
            }
        }
        final Switch[] master = new Switch[1];
        master[0] = makeSwitch("Enable Sound Events", anyOn);
        body.addView(master[0]);

        final Switch[] eventSwitches = new Switch[EVENT_ROWS.length];
        for (int i = 0; i < EVENT_ROWS.length; i++) {
            final String label = EVENT_ROWS[i][0];
            final String settingKey = EVENT_ROWS[i][1];
            final String soundKey = EVENT_ROWS[i][2];

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));

            TextView tv = new TextView(activity);
            tv.setText(label);
            tv.setTextColor(TEXT);
            tv.setTextSize(13);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Switch sw = new Switch(activity);
            sw.setChecked(settings.soundEvent(settingKey));
            row.addView(sw);
            eventSwitches[i] = sw;

            TextView play = new TextView(activity);
            play.setText("Play");
            play.setTextColor(0xFF000000);
            play.setTextSize(11);
            play.setTypeface(null, Typeface.BOLD);
            play.setBackgroundResource(R.drawable.bg_btn_accent);
            play.setPadding(dp(10), dp(5), dp(10), dp(5));
            play.setClickable(true);
            play.setOnClickListener(v -> Sounds.play(activity, settings.soundScheme, soundKey));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.leftMargin = dp(8);
            row.addView(play, plp);

            body.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        final Switch[] tts = new Switch[1];
        tts[0] = makeSwitch("Enable Text-To-Speech Events", settings.tts);
        body.addView(tts[0]);

        final Switch[] share = new Switch[1];
        share[0] = makeSwitch("Share my profile picture with other ColliderTalk users", settings.shareProfilePicture);
        body.addView(share[0]);
        addHint(body, "Off by default. When on, your picture is sent to others and may appear in some TeamTalk clients' private messages.");

        addButton(body, "Apply Notification Settings", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            boolean on = master[0].isChecked();
            for (int i = 0; i < EVENT_ROWS.length; i++) {
                settings.setSoundEvent(EVENT_ROWS[i][1], on && eventSwitches[i].isChecked());
            }
            settings.tts = tts[0].isChecked();
            settings.monitorDmNotifications = dm[0].isChecked();
            settings.shareProfilePicture = share[0].isChecked();
            settings.soundScheme = schemeArr[schemeSel[0]];
            settings.save();
            info("Notifications", "Sound scheme set to: " + settings.soundScheme);
        });
    }

    private void importScheme(Uri treeUri) {
        File target = null;
        try {
            ContentResolver cr = activity.getContentResolver();
            String treeId = DocumentsContract.getTreeDocumentId(treeUri);
            String name = treeId;
            int colon = name.indexOf(':');
            if (colon >= 0) {
                name = name.substring(colon + 1);
            }
            int slash = name.lastIndexOf('/');
            if (slash >= 0) {
                name = name.substring(slash + 1);
            }
            name = name.trim();
            if (name.isEmpty()) {
                name = "scheme_" + System.currentTimeMillis();
            }
            File root = new File(activity.getFilesDir(), "sound_schemes");
            target = new File(root, name);
            if (target.exists()) {
                info("Import Sound Scheme", "A sound scheme named '" + name + "' already exists.");
                return;
            }
            if (!target.mkdirs()) {
                info("Import Sound Scheme", "Could not create the sound scheme folder.");
                return;
            }
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId);
            Cursor cur = cr.query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
            int copied = 0;
            while (cur != null && cur.moveToNext()) {
                String docId = cur.getString(0);
                String displayName = cur.getString(1);
                String mime = cur.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    continue;
                }
                if (displayName == null || displayName.contains("/") || displayName.contains("..")) {
                    continue;
                }
                InputStream in = null;
                FileOutputStream out = null;
                try {
                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    in = cr.openInputStream(docUri);
                    if (in == null) {
                        continue;
                    }
                    out = new FileOutputStream(new File(target, displayName));
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    copied++;
                } catch (Exception ignored) {
                } finally {
                    try {
                        if (in != null) {
                            in.close();
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        if (out != null) {
                            out.close();
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (cur != null) {
                cur.close();
            }
            if (copied == 0) {
                deleteFolder(target);
                info("Import Sound Scheme", "No sound files found in that folder.");
                return;
            }
            settings.soundScheme = name;
            settings.save();
            showNotifications();
            info("Import Sound Scheme", "Imported sound scheme: " + name);
        } catch (Exception e) {
            if (target != null) {
                deleteFolder(target);
            }
            info("Import Sound Scheme", "Could not import sound scheme: " + e.getMessage());
        }
    }

    private static void deleteFolder(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    // ---- 7. Shortcuts ----

    private void showShortcuts() {
        LinearLayout body = subPage("Shortcuts");
        addDesc(body, "Choose your own shortcut keys for common actions. Leave a field blank to disable that action.");
        addHint(body, "Keyboard shortcuts are used by the Windows version. They are saved here but do not run on Android.");

        final EditText[] inputs = new EditText[SettingsStore.SHORTCUT_KEYS.length];
        for (int i = 0; i < SettingsStore.SHORTCUT_KEYS.length; i++) {
            final String key = SettingsStore.SHORTCUT_KEYS[i];
            TextView label = new TextView(activity);
            label.setText(SettingsStore.SHORTCUT_LABELS[i]);
            label.setTextColor(TEXT);
            label.setTextSize(13);
            label.setPadding(0, dp(8), 0, dp(2));
            body.addView(label);

            EditText edit = makeInput("Ctrl+Shift+Key", settings.shortcut(key), false);
            inputs[i] = edit;
            body.addView(edit, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        addButton(body, "Apply Shortcuts", R.drawable.bg_btn_accent, 0xFF000000, () -> {
            for (int i = 0; i < SettingsStore.SHORTCUT_KEYS.length; i++) {
                settings.setShortcut(SettingsStore.SHORTCUT_KEYS[i], inputs[i].getText().toString().trim());
            }
            settings.save();
            info("Shortcuts", "Shortcuts updated.");
        });
    }

    // ---- 8. Help ----

    private void showHelp() {
        LinearLayout body = subPage("Help");
        TextView tv = new TextView(activity);
        tv.setText(HELP_TEXT);
        tv.setTextColor(TEXT);
        tv.setTextSize(13);
        tv.setLineSpacing(dp(3), 1f);
        body.addView(tv);
    }

    // ---- 9. About ----

    private void showAbout() {
        LinearLayout body = subPage("About");
        TextView title = new TextView(activity);
        title.setText("ColliderTalk");
        title.setTextColor(ACCENT);
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        body.addView(title);

        TextView ver = new TextView(activity);
        ver.setText("Version " + BuildConfig.VERSION_NAME + " (Android)");
        ver.setTextColor(DIM);
        ver.setTextSize(12);
        ver.setPadding(0, dp(2), 0, dp(12));
        body.addView(ver);

        TextView desc = new TextView(activity);
        desc.setText("ColliderTalk is a TeamTalk5 voice, video and text client. "
                + "This Android build uses the official BearWare TeamTalk SDK. "
                + "The desktop version is built with Python and PySide6 (Qt).");
        desc.setTextColor(TEXT);
        desc.setTextSize(13);
        body.addView(desc);
    }

    // ---- Activity results (picture picker, sound scheme folder) ----

    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_IMAGE) {
            Bitmap bmp = Avatars.decodeSampled(activity, uri, 512);
            if (bmp == null || !Avatars.saveProfile(activity, bmp)) {
                info("Error", "Could not load image.");
                return;
            }
            settings.profilePath = Avatars.profileFile(activity).getAbsolutePath();
            settings.save();
            updateProfilePreview();
        } else if (requestCode == REQ_PICK_SCHEME) {
            importScheme(uri);
        }
    }
}
