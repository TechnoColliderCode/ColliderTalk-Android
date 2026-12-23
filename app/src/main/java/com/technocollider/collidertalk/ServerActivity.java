package com.technocollider.collidertalk;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dk.bearware.Channel;
import dk.bearware.ClientErrorMsg;
import dk.bearware.ClientFlag;
import dk.bearware.SoundDeviceConstants;
import dk.bearware.SoundDeviceEffects;
import dk.bearware.SoundLevel;
import dk.bearware.StreamType;
import dk.bearware.TeamTalk5;
import dk.bearware.TeamTalkBase;
import dk.bearware.TextMessage;
import dk.bearware.TextMsgType;
import dk.bearware.User;
import dk.bearware.UserAccount;
import dk.bearware.UserState;
import dk.bearware.events.ClientEventListener;
import dk.bearware.events.TeamTalkEventHandler;

/**
 * Server screen: header, channel sidebar, voice grid, chat panel and control bar.
 * Same sections and look as the ColliderTalk server page on Windows, stacked for a phone screen.
 */
public class ServerActivity extends Activity implements
        ClientEventListener.OnConnectSuccessListener,
        ClientEventListener.OnConnectFailedListener,
        ClientEventListener.OnConnectionLostListener,
        ClientEventListener.OnCmdMyselfLoggedInListener,
        ClientEventListener.OnCmdMyselfLoggedOutListener,
        ClientEventListener.OnCmdUserLoggedInListener,
        ClientEventListener.OnCmdUserLoggedOutListener,
        ClientEventListener.OnCmdUserUpdateListener,
        ClientEventListener.OnCmdUserJoinedChannelListener,
        ClientEventListener.OnCmdUserLeftChannelListener,
        ClientEventListener.OnCmdUserTextMessageListener,
        ClientEventListener.OnCmdChannelNewListener,
        ClientEventListener.OnCmdChannelUpdateListener,
        ClientEventListener.OnCmdChannelRemoveListener,
        ClientEventListener.OnCmdErrorListener,
        ClientEventListener.OnUserStateChangeListener {

    private static final int REQ_RECORD_AUDIO = 1002;
    private static final int STATUSMODE_AWAY = 0x01;
    private static final int STATUSMODE_BUSY = 0x02;
    private static final int STATUSMODE_QUESTION = 0x04;
    private static final String PFP_PREFIX = "CTPFP|";
    private static final int PFP_CHUNK = 380;

    private String host = "";
    private String username = "";
    private String password = "";
    private String channelPath = "";
    private String nickname = "";
    private int tcpPort = 10333;
    private int udpPort = 10333;
    private boolean encrypted = false;

    private TeamTalkBase ttclient;
    private TeamTalkEventHandler eventHandler;
    private SettingsStore settings;
    private boolean autoMicDone = false;
    private boolean reconnecting = false;
    private String serverLabel = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, User> users = new HashMap<>();
    private final Map<Integer, Channel> channels = new HashMap<>();
    private final Map<String, Map<Integer, String>> pfpParts = new HashMap<>();
    private final Set<Integer> expandedChannels = new HashSet<>();
    private final Map<String, Bitmap> channelAvatars = new HashMap<>();
    private static final int[] MEMBER_AVATAR_COLORS = {
            0xFF5865F2, 0xFF3BA55D, 0xFFFAA81A, 0xFFED4245,
            0xFFEB459E, 0xFF00B0F4, 0xFF9B59B6, 0xFF1ABC9C
    };
    private long lastPfpSent = 0;
    private TextToSpeech ttsEngine;
    private boolean ttsReady = false;

    private boolean loggedIn = false;
    private boolean voiceOn = false;
    private boolean deafened = false;
    private boolean duplexMode = false;
    private int myChannelId = 0;

    private TextView statusText;
    private TextView chatLog;
    private LinearLayout channelList;
    private GridLayout voiceGrid;
    private EditText chatInput;
    private ScrollView chatScroll;
    private ImageButton micButton;
    private ImageButton deafenButton;

    // Top icon tab bar and its pages
    private ImageButton tabChannels;
    private ImageButton tabPeople;
    private ImageButton tabChat;
    private ImageButton tabPrivate;
    private ImageButton tabMedia;
    private ImageButton tabFiles;
    private ImageButton tabStreaming;
    private View pageChannels;
    private View pagePeople;
    private View pageChat;
    private View pagePrivate;
    private View pagePlaceholder;
    private TextView placeholderTitle;
    private TextView placeholderText;
    private TextView privateTarget;
    private TextView privateLog;
    private EditText privateInput;
    private ScrollView privateScroll;
    private int currentTab = 0;
    private int privateTargetId = -1;

    private final Runnable pollEvents = new Runnable() {
        @Override
        public void run() {
            if (ttclient != null) {
                try {
                    while (eventHandler.processEvent(ttclient, 0)) {
                        // process all queued TeamTalk events
                    }
                } catch (Exception e) {
                    appendChat("[error] " + e.getMessage());
                }
            }
            handler.postDelayed(this, 100);
        }
    };

    private final Runnable reconnectRunnable = new Runnable() {
        @Override
        public void run() {
            reconnecting = false;
            if (isFinishing() || isDestroyed() || ttclient == null) {
                return;
            }
            setStatus("Connecting to " + host + "...");
            try {
                ttclient.disconnect();
            } catch (Exception ignored) {
            }
            if (!ttclient.connect(host, tcpPort, udpPort, 0, 0, encrypted)) {
                setStatus("Could not start connection");
            }
        }
    };

    public static Intent newIntent(Context ctx, ServerStore.ServerEntry e) {
        Intent i = new Intent(ctx, ServerActivity.class);
        i.putExtra("name", e.name);
        i.putExtra("host", e.host);
        i.putExtra("tcpPort", e.tcpPort);
        i.putExtra("udpPort", e.udpPort);
        i.putExtra("username", e.username);
        i.putExtra("password", e.password);
        i.putExtra("channel", e.channel);
        i.putExtra("nickname", e.nickname);
        i.putExtra("encrypted", e.encrypted);
        return i;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_server);
        applySystemBarInsets(findViewById(R.id.serverRoot));

        Intent intent = getIntent();
        String serverName = intent.getStringExtra("name");
        host = nullToEmpty(intent.getStringExtra("host"));
        username = nullToEmpty(intent.getStringExtra("username"));
        password = nullToEmpty(intent.getStringExtra("password"));
        channelPath = nullToEmpty(intent.getStringExtra("channel"));
        nickname = nullToEmpty(intent.getStringExtra("nickname"));
        tcpPort = intent.getIntExtra("tcpPort", 10333);
        udpPort = intent.getIntExtra("udpPort", 10333);
        encrypted = intent.getBooleanExtra("encrypted", false);
        settings = new SettingsStore(this);
        if (settings.tts) {
            try {
                ttsEngine = new TextToSpeech(this, status -> {
                    if (status == TextToSpeech.SUCCESS) {
                        try {
                            ttsEngine.setLanguage(Locale.US);
                        } catch (Throwable ignored) {
                        }
                        ttsReady = true;
                    }
                });
            } catch (Throwable ignored) {
            }
        }

        TextView serverTitle = findViewById(R.id.serverTitle);
        TextView serverSub = findViewById(R.id.serverSub);
        statusText = findViewById(R.id.statusText);
        chatLog = findViewById(R.id.chatLog);
        channelList = findViewById(R.id.channelList);
        voiceGrid = findViewById(R.id.voiceGrid);
        chatInput = findViewById(R.id.chatInput);
        chatScroll = findViewById(R.id.chatScroll);
        micButton = findViewById(R.id.micButton);
        deafenButton = findViewById(R.id.deafenButton);

        tabChannels = findViewById(R.id.tabChannels);
        tabPeople = findViewById(R.id.tabPeople);
        tabChat = findViewById(R.id.tabChat);
        tabPrivate = findViewById(R.id.tabPrivate);
        tabMedia = findViewById(R.id.tabMedia);
        tabFiles = findViewById(R.id.tabFiles);
        tabStreaming = findViewById(R.id.tabStreaming);
        pageChannels = findViewById(R.id.pageChannels);
        pagePeople = findViewById(R.id.pagePeople);
        pageChat = findViewById(R.id.pageChat);
        pagePrivate = findViewById(R.id.pagePrivate);
        pagePlaceholder = findViewById(R.id.pagePlaceholder);
        placeholderTitle = findViewById(R.id.placeholderTitle);
        placeholderText = findViewById(R.id.placeholderText);
        privateTarget = findViewById(R.id.privateTarget);
        privateLog = findViewById(R.id.privateLog);
        privateInput = findViewById(R.id.privateInput);
        privateScroll = findViewById(R.id.privateScroll);

        serverLabel = TextUtils.isEmpty(serverName) ? host : serverName;
        serverTitle.setText(serverLabel);
        serverSub.setText(host + ":" + tcpPort);

        try {
            TeamTalk5.loadLibrary();
        } catch (Throwable t) {
            setStatus("TeamTalk SDK not loaded: " + t.getMessage());
        }
        if (!TextUtils.isEmpty(BuildConfig.TEAMTALK_REG_NAME)
                && !TextUtils.isEmpty(BuildConfig.TEAMTALK_REG_KEY)) {
            try {
                TeamTalk5.setLicenseInformation(
                        BuildConfig.TEAMTALK_REG_NAME, BuildConfig.TEAMTALK_REG_KEY);
            } catch (Throwable t) {
                appendChat("[license] " + t.getMessage());
            }
        }

        ttclient = new TeamTalk5();
        eventHandler = new TeamTalkEventHandler();
        eventHandler.registerOnConnectSuccessListener(this, true);
        eventHandler.registerOnConnectFailedListener(this, true);
        eventHandler.registerOnConnectionLostListener(this, true);
        eventHandler.registerOnCmdMyselfLoggedIn(this, true);
        eventHandler.registerOnCmdMyselfLoggedOut(this, true);
        eventHandler.registerOnCmdUserLoggedIn(this, true);
        eventHandler.registerOnCmdUserLoggedOut(this, true);
        eventHandler.registerOnCmdUserUpdate(this, true);
        eventHandler.registerOnCmdUserJoinedChannel(this, true);
        eventHandler.registerOnCmdUserLeftChannel(this, true);
        eventHandler.registerOnCmdUserTextMessage(this, true);
        eventHandler.registerOnCmdChannelNew(this, true);
        eventHandler.registerOnCmdChannelUpdate(this, true);
        eventHandler.registerOnCmdChannelRemove(this, true);
        eventHandler.registerOnCmdError(this, true);
        eventHandler.registerOnUserStateChange(this, true);

        findViewById(R.id.leaveButton).setOnClickListener(v -> finish());
        tabChat.setOnClickListener(v -> showTab(0));
        tabChannels.setOnClickListener(v -> showTab(1));
        tabPeople.setOnClickListener(v -> showTab(2));
        tabPrivate.setOnClickListener(v -> showTab(3));
        tabMedia.setOnClickListener(v -> showTab(4));
        tabFiles.setOnClickListener(v -> showTab(5));
        tabStreaming.setOnClickListener(v -> showTab(6));
        CallService.setListener(new CallService.Listener() {
            @Override
            public void onCallMuteToggle() {
                toggleMic();
            }

            @Override
            public void onCallLeave() {
                finish();
            }
        });
        privateTarget.setOnClickListener(v -> pickPrivateTarget());
        findViewById(R.id.privateSend).setOnClickListener(v -> sendPrivate());
        privateInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendPrivate();
                return true;
            }
            return false;
        });
        micButton.setOnClickListener(v -> toggleMic());
        deafenButton.setOnClickListener(v -> toggleDeafen());
        findViewById(R.id.sendButton).setOnClickListener(v -> sendChat());
        chatInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat();
                return true;
            }
            return false;
        });

        updateMicButton();
        updateDeafenButton();
        showTab(1);
        rebuildAll();
        handler.post(pollEvents);

        setStatus("Connecting to " + host + "...");
        boolean ok = ttclient.connect(host, tcpPort, udpPort, 0, 0, encrypted);
        if (!ok) {
            setStatus("Could not start connection");
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(pollEvents);
        handler.removeCallbacks(reconnectRunnable);
        if (ttclient != null) {
            try {
                stopVoice();
                ttclient.disconnect();
                closeAudio();
                ttclient.closeTeamTalk();
            } catch (Exception ignored) {
            }
            ttclient = null;
        }
        CallService.setListener(null);
        CallService.stop(this);
        if (ttsEngine != null) {
            try {
                ttsEngine.stop();
                ttsEngine.shutdown();
            } catch (Throwable ignored) {
            }
            ttsEngine = null;
        }
        if (eventHandler != null) {
            eventHandler.unregisterListener(this);
        }
        super.onDestroy();
    }

    /** TeamTalk X style: going back keeps the call on in the background. Use Leave to hang up. */
    @Override
    public void onBackPressed() {
        if (loggedIn || voiceOn) {
            Toast.makeText(this, "Call kept in the background. Tap Leave to hang up.",
                    Toast.LENGTH_SHORT).show();
            moveTaskToBack(true);
        } else {
            super.onBackPressed();
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Keeps the top bar below the status bar and the controls above the Samsung nav buttons. */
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

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void setStatus(String text) {
        if (TextUtils.isEmpty(text)) {
            statusText.setVisibility(View.GONE);
        } else {
            statusText.setText(text);
            statusText.setVisibility(View.VISIBLE);
        }
    }

    private void appendChat(String line) {
        chatLog.append(line + "\n");
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ---- Top icon tabs and pages ----

    private void showTab(int index) {
        currentTab = index;
        pageChat.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageChannels.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pagePeople.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        pagePrivate.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        pagePlaceholder.setVisibility(index >= 4 ? View.VISIBLE : View.GONE);
        if (index == 4) {
            placeholderTitle.setText("Media");
            placeholderText.setText("Media file playback is not in this Android build yet.");
        } else if (index == 5) {
            placeholderTitle.setText("Files");
            placeholderText.setText("The server file list and file transfer are not in this Android build yet.");
        } else if (index == 6) {
            placeholderTitle.setText("Streaming");
            placeholderText.setText("Media streaming is not in this Android build yet.");
        }
        int accent = 0xFF00D4AA;
        int dim = 0xFF888888;
        tabChat.setColorFilter(currentTab == 0 ? accent : dim);
        tabChannels.setColorFilter(currentTab == 1 ? accent : dim);
        tabPeople.setColorFilter(currentTab == 2 ? accent : dim);
        tabPrivate.setColorFilter(currentTab == 3 ? accent : dim);
        tabMedia.setColorFilter(currentTab == 4 ? accent : dim);
        tabFiles.setColorFilter(currentTab == 5 ? accent : dim);
        tabStreaming.setColorFilter(currentTab == 6 ? accent : dim);
        if (index == 0) {
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        } else if (index == 3) {
            privateScroll.post(() -> privateScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void appendPrivate(String line) {
        privateLog.append(line + "\n");
        privateScroll.post(() -> privateScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void pickPrivateTarget() {
        if (ttclient == null) {
            return;
        }
        int myId = ttclient.getMyUserID();
        final List<User> targets = new ArrayList<>();
        for (User u : users.values()) {
            if (u.nUserID != myId) {
                targets.add(u);
            }
        }
        Collections.sort(targets, (a, b) ->
                displayName(a).toLowerCase(Locale.ROOT)
                        .compareTo(displayName(b).toLowerCase(Locale.ROOT)));
        if (targets.isEmpty()) {
            appendPrivate("[private] No other users online");
            return;
        }
        final String[] names = new String[targets.size()];
        int checked = -1;
        for (int i = 0; i < targets.size(); i++) {
            names[i] = displayName(targets.get(i));
            if (targets.get(i).nUserID == privateTargetId) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Send private message to")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    privateTargetId = targets.get(which).nUserID;
                    privateTarget.setText("To: " + names[which] + " \u25BE");
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void sendPrivate() {
        if (ttclient == null || !loggedIn) {
            return;
        }
        String text = privateInput.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        if (privateTargetId <= 0 || !users.containsKey(privateTargetId)) {
            appendPrivate("[private] Pick a user first (tap To:)");
            return;
        }
        TextMessage msg = new TextMessage();
        msg.nMsgType = TextMsgType.MSGTYPE_USER;
        msg.nToUserID = privateTargetId;
        msg.szMessage = text;
        int cmdid = ttclient.doTextMessage(msg);
        if (cmdid <= 0) {
            appendPrivate("[private] Send failed");
        } else {
            privateInput.setText("");
            playSound("message_self", "message_self");
        }
    }

    private void sendChat() {
        if (ttclient == null || !loggedIn) {
            return;
        }
        String text = chatInput.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        if (myChannelId == 0) {
            appendChat("[chat] Join a channel first");
            return;
        }
        TextMessage msg = new TextMessage();
        msg.nMsgType = TextMsgType.MSGTYPE_CHANNEL;
        msg.nChannelID = myChannelId;
        msg.szMessage = text;
        int cmdid = ttclient.doTextMessage(msg);
        if (cmdid <= 0) {
            appendChat("[chat] Send failed");
        } else {
            chatInput.setText("");
            playSound("message_self", "message_self");
        }
    }

    // ---- Voice controls ----

    private void toggleMic() {
        if (ttclient == null) {
            return;
        }
        if (!loggedIn) {
            appendChat("[voice] Connect and join a server first");
            return;
        }
        if (voiceOn) {
            stopVoice();
        } else {
            startVoice();
        }
    }

    private void startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        if (deafened) {
            deafened = false;
            ttclient.setSoundOutputMute(false);
            updateDeafenButton();
        }
        if (settings.echoCancellation && !duplexMode
                && (ttclient.getFlags() & ClientFlag.CLIENT_SNDINOUTPUT_DUPLEX) == 0) {
            initAudioDevices();
            applyOutputSettings();
        }
        if ((ttclient.getFlags() & ClientFlag.CLIENT_SNDINPUT_READY) == 0
                && !ttclient.initSoundInputDevice(inputDeviceId())) {
            appendChat("[voice] Microphone could not start");
            return;
        }
        if (!ttclient.enableVoiceTransmission(true)) {
            appendChat("[voice] Voice send could not start");
            return;
        }
        applyInputSettings();
        voiceOn = true;
        CallService.setMicOn(this, true);
        updateMicButton();
        rebuildVoiceGrid();
    }

    private void stopVoice() {
        if (ttclient != null && voiceOn) {
            try {
                ttclient.enableVoiceTransmission(false);
            } catch (Throwable ignored) {
            }
            // In duplex mode the microphone stays open for echo cancellation.
            // Mute only stops the voice send.
            if (!duplexMode) {
                try {
                    ttclient.closeSoundInputDevice();
                } catch (Throwable ignored) {
                }
            }
        }
        voiceOn = false;
        CallService.setMicOn(this, false);
        updateMicButton();
        if (voiceGrid != null) {
            rebuildVoiceGrid();
        }
    }

    private void toggleDeafen() {
        if (ttclient == null) {
            return;
        }
        deafened = !deafened;
        if (deafened) {
            stopVoice();
            ttclient.setSoundOutputMute(true);
            playSound("mute_all", "mute_all");
        } else {
            ttclient.setSoundOutputMute(false);
            playSound("unmute_all", "mute_all");
        }
        updateDeafenButton();
        rebuildVoiceGrid();
    }

    private void updateMicButton() {
        micButton.setBackgroundResource(voiceOn ? R.drawable.bg_round_on : R.drawable.bg_round_red);
        micButton.setImageResource(voiceOn ? R.drawable.ic_mic : R.drawable.ic_mic_off);
        micButton.setColorFilter(voiceOn ? 0xFF202124 : 0xFFFFFFFF);
    }

    private void updateDeafenButton() {
        deafenButton.setBackgroundResource(deafened ? R.drawable.bg_round_red : R.drawable.bg_round_off);
        deafenButton.setColorFilter(0xFFFFFFFF);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startVoice();
        } else {
            appendChat("[voice] Microphone permission is needed to talk");
        }
    }

    // ---- Voice settings from SettingsStore ----

    private int inputDeviceId() {
        return settings.inputDevice > 0
                ? settings.inputDevice
                : SoundDeviceConstants.TT_SOUNDDEVICE_ID_OPENSLES_DEFAULT;
    }

    private int outputDeviceId() {
        return settings.outputDevice > 0
                ? settings.outputDevice
                : SoundDeviceConstants.TT_SOUNDDEVICE_ID_OPENSLES_DEFAULT;
    }

    private void playSound(String soundKey, String eventKey) {
        if (settings.soundEvent(eventKey)) {
            Sounds.play(this, settings.soundScheme, soundKey);
        }
    }

    private void speakEvent(String text) {
        if (settings.tts && ttsReady && ttsEngine != null && !TextUtils.isEmpty(text)) {
            try {
                ttsEngine.speak(text, TextToSpeech.QUEUE_ADD, null, "ct");
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyOutputSettings() {
        if (ttclient == null) {
            return;
        }
        int volume = (int) Math.round(SoundLevel.SOUND_VOLUME_DEFAULT * (settings.outputVolume / 100.0));
        ttclient.setSoundOutputVolume(
                Math.max(0, Math.min(SoundLevel.SOUND_VOLUME_MAX, volume)));
        applySoundEffects();
    }

    private void applySoundEffects() {
        if (ttclient == null) {
            return;
        }
        SoundDeviceEffects fx = new SoundDeviceEffects();
        fx.bEnableAGC = settings.agc;
        fx.bEnableDenoise = settings.denoise;
        fx.bEnableEchoCancellation = settings.echoCancellation;
        try {
            ttclient.setSoundDeviceEffects(fx);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Starts the sound output, and with echo cancellation on, the duplex voice device.
     * The phone's echo canceller works in duplex mode with the voice communication device.
     * This stops the speaker sound from going back into the microphone when the mic is on.
     */
    private void initAudioDevices() {
        if (ttclient == null) {
            return;
        }
        try {
            if (settings.echoCancellation && !duplexMode
                    && (ttclient.getFlags() & ClientFlag.CLIENT_SNDINOUTPUT_DUPLEX) == 0) {
                applySoundEffects();
                boolean ok = ttclient.initSoundDuplexDevices(
                        SoundDeviceConstants.TT_SOUNDDEVICE_ID_OPENSLES_VOICECOM,
                        SoundDeviceConstants.TT_SOUNDDEVICE_ID_OPENSLES_VOICECOM);
                duplexMode = ok;
            }
            if (!duplexMode && (ttclient.getFlags() & ClientFlag.CLIENT_SNDOUTPUT_READY) == 0) {
                ttclient.initSoundOutputDevice(outputDeviceId());
            }
        } catch (Throwable ignored) {
        }
    }

    private void closeAudio() {
        if (ttclient == null) {
            return;
        }
        if (duplexMode) {
            try {
                ttclient.closeSoundDuplexDevices();
            } catch (Throwable ignored) {
            }
            duplexMode = false;
            return;
        }
        try {
            ttclient.closeSoundInputDevice();
        } catch (Throwable ignored) {
        }
        try {
            ttclient.closeSoundOutputDevice();
        } catch (Throwable ignored) {
        }
    }

    private void applyInputSettings() {
        if (ttclient == null) {
            return;
        }
        int gain = (int) Math.round(SoundLevel.SOUND_GAIN_DEFAULT * settings.inputGain);
        ttclient.setSoundInputGainLevel(
                Math.max(0, Math.min(SoundLevel.SOUND_GAIN_MAX, gain)));
        ttclient.enableVoiceActivation(settings.voiceActivation);
        int level = (int) Math.round(SoundLevel.SOUND_VOLUME_MAX * settings.voiceActivationLevel);
        ttclient.setVoiceActivationLevel(
                Math.max(0, Math.min(SoundLevel.SOUND_VOLUME_MAX, level)));
    }

    private void applyUserMutes() {
        if (ttclient == null) {
            return;
        }
        int myId = ttclient.getMyUserID();
        for (User u : users.values()) {
            if (u.nUserID == myId) {
                continue;
            }
            if (settings.isVoiceMuted(host, tcpPort, u.szUsername)) {
                ttclient.setUserMute(u.nUserID, StreamType.STREAMTYPE_VOICE, true);
            }
            if (settings.isMediaMuted(host, tcpPort, u.szUsername)) {
                ttclient.setUserMute(u.nUserID, StreamType.STREAMTYPE_MEDIAFILE_AUDIO, true);
            }
        }
    }

    // ---- Channel list and voice grid ----

    private String displayName(User u) {
        if (!TextUtils.isEmpty(u.szNickname)) {
            return u.szNickname;
        }
        if (!TextUtils.isEmpty(u.szUsername)) {
            return u.szUsername;
        }
        return "#" + u.nUserID;
    }

    private List<User> usersInChannel(int channelId) {
        List<User> list = new ArrayList<>();
        if (channelId == 0) {
            return list;
        }
        for (User u : users.values()) {
            if (u.nChannelID == channelId) {
                list.add(u);
            }
        }
        Collections.sort(list, (a, b) ->
                displayName(a).toLowerCase(Locale.ROOT).compareTo(displayName(b).toLowerCase(Locale.ROOT)));
        return list;
    }

    private List<Channel> rootChannels() {
        List<Channel> roots = new ArrayList<>();
        for (Channel c : channels.values()) {
            if (c.nParentID == 0 || !channels.containsKey(c.nParentID)) {
                roots.add(c);
            }
        }
        Collections.sort(roots, (a, b) ->
                String.valueOf(a.szName).compareTo(String.valueOf(b.szName)));
        return roots;
    }

    private List<Channel> childChannels(int parentId) {
        List<Channel> kids = new ArrayList<>();
        for (Channel c : channels.values()) {
            if (c.nParentID == parentId) {
                kids.add(c);
            }
        }
        Collections.sort(kids, (a, b) ->
                String.valueOf(a.szName).compareTo(String.valueOf(b.szName)));
        return kids;
    }

    private static boolean isVoiceChannel(Channel c) {
        String n = c.szName == null ? "" : c.szName.toLowerCase(Locale.ROOT);
        return n.contains("voice") || c.nMaxUsers > 0;
    }

    private static boolean hasPassword(Channel c) {
        return c.bPassword || !TextUtils.isEmpty(c.szPassword);
    }

    /** Same channel icon as the Windows ColliderTalk channel list. */
    private static String channelPrefix(Channel c) {
        boolean voice = isVoiceChannel(c);
        boolean pwd = hasPassword(c);
        if (voice && pwd) {
            return "\uD83D\uDD0A\uD83D\uDD12 ";
        }
        if (voice) {
            return "\uD83D\uDD0A ";
        }
        if (pwd) {
            return "# \uD83D\uDD12 ";
        }
        return "#  ";
    }

    private void rebuildAll() {
        rebuildChannelList();
        rebuildVoiceGrid();
    }

    /** Windows channel sidebar: channel tree with the people in each channel. */
    private void rebuildChannelList() {
        if (channelList == null || ttclient == null) {
            return;
        }
        channelList.removeAllViews();
        if (channels.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No channels found");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(12);
            empty.setPadding(dp(20), dp(16), dp(20), dp(16));
            channelList.addView(empty);
            return;
        }
        int myId = ttclient.getMyUserID();
        // Keep the channel I am in open, like Windows does.
        if (myChannelId > 0) {
            int cid = myChannelId;
            Set<Integer> guard = new HashSet<>();
            while (cid > 0 && channels.containsKey(cid) && guard.add(cid)
                    && guard.size() <= 30) {
                expandedChannels.add(cid);
                cid = channels.get(cid).nParentID;
            }
        }
        for (Channel c : rootChannels()) {
            addChannelNode(c, 0, myId, new HashSet<>());
        }
    }

    private void addChannelNode(Channel c, int depth, int myId, Set<Integer> seen) {
        if (c == null || depth > 12 || !seen.add(c.nChannelID)) {
            return;
        }
        List<User> members = usersInChannel(c.nChannelID);
        List<Channel> kids = childChannels(c.nChannelID);
        boolean topLevel = c.nParentID == 0 || !channels.containsKey(c.nParentID);
        boolean hasKids = !members.isEmpty() || !kids.isEmpty();
        // Top-level channels always stay open and have no close arrow.
        boolean open = topLevel || expandedChannels.contains(c.nChannelID);
        boolean active = c.nChannelID == myChannelId;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(32));
        row.setPadding(dp(2 + depth * 28), dp(4), dp(8), dp(4));
        row.setBackgroundResource(active ? R.drawable.bg_channel_active : R.drawable.bg_list_item);
        if (depth > 0) {
            TextView arrow = new TextView(this);
            arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(32)));
            arrow.setGravity(Gravity.CENTER);
            arrow.setTextSize(12);
            arrow.setTextColor(0xFF888888);
            arrow.setBackgroundResource(R.drawable.bg_list_item);
            if (hasKids) {
                arrow.setText(open ? "\u25BE" : "\u25B8");
                arrow.setClickable(true);
                arrow.setFocusable(true);
                final int cid = c.nChannelID;
                arrow.setOnClickListener(v -> {
                    if (!expandedChannels.remove(cid)) {
                        expandedChannels.add(cid);
                    }
                    rebuildChannelList();
                });
            } else {
                arrow.setClickable(false);
            }
            row.addView(arrow);
        }
        TextView tv = new TextView(this);
        tv.setText(channelPrefix(c) + c.szName + "  (" + members.size() + ")");
        tv.setTextSize(13);
        tv.setTextColor(active ? 0xFF00D4AA : 0xFF888888);
        if (active) {
            tv.setTypeface(null, Typeface.BOLD);
        }
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv);
        row.setOnClickListener(v -> joinChannel(c));
        channelList.addView(row);

        if (!open) {
            return;
        }
        for (User u : members) {
            addMemberRow(u, depth + 1, myId);
        }
        for (Channel ch : kids) {
            addChannelNode(ch, depth + 1, myId, seen);
        }
    }

    private void addMemberRow(User u, int depth, int myId) {
        boolean isMe = myId > 0 && u.nUserID == myId;
        String raw = displayName(u).trim();
        if (raw.isEmpty()) {
            raw = "?";
        }
        String name = raw + (isMe ? " (you)" : "");
        boolean talking = (u.uUserState & 1) != 0;
        boolean muted = (u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0;
        String prefix = talking ? "\uD83D\uDD0A " : (muted ? "\uD83D\uDD07 " : "\u2022 ");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(32));
        row.setPadding(dp(2 + depth * 28), dp(4), dp(6), dp(4));
        row.setBackgroundResource(R.drawable.bg_list_item);

        int sz = dp(20);
        Bitmap bmp = memberAvatar(u, raw, isMe);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
            iv.setImageDrawable(Avatars.circle(bmp, sz));
            row.addView(iv);
        } else {
            TextView av = new TextView(this);
            av.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            int sum = 0;
            for (int i = 0; i < raw.length(); i++) {
                sum += raw.charAt(i);
            }
            g.setColor(MEMBER_AVATAR_COLORS[sum % MEMBER_AVATAR_COLORS.length]);
            av.setBackground(g);
            av.setGravity(Gravity.CENTER);
            av.setText(raw.substring(0, 1).toUpperCase(Locale.ROOT));
            av.setTextColor(0xFFFFFFFF);
            av.setTextSize(10);
            av.setTypeface(null, Typeface.BOLD);
            row.addView(av);
        }

        TextView tv = new TextView(this);
        tv.setText(prefix + name);
        tv.setTextSize(13);
        tv.setTextColor(isMe ? 0xFF00D4AA : 0xFF888888);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(6);
        tv.setLayoutParams(lp);
        row.addView(tv);

        if (!isMe) {
            row.setOnClickListener(v -> showUserProperties(u));
            ImageButton msg = new ImageButton(this);
            int bs = dp(32);
            msg.setLayoutParams(new LinearLayout.LayoutParams(bs, bs));
            msg.setBackgroundResource(R.drawable.bg_list_item);
            msg.setImageResource(R.drawable.ic_chat);
            msg.setColorFilter(0xFF00D4AA);
            msg.setScaleType(ImageView.ScaleType.FIT_CENTER);
            msg.setPadding(dp(7), dp(7), dp(7), dp(7));
            msg.setContentDescription("Message " + raw);
            msg.setOnClickListener(v -> openPrivateWith(u));
            row.addView(msg);
        }
        channelList.addView(row);
    }

    /** User properties dialog, like TeamTalk Plus. */
    private void showUserProperties(User u) {
        if (u == null) {
            return;
        }
        boolean isMe = ttclient != null && u.nUserID == ttclient.getMyUserID();
        StringBuilder sb = new StringBuilder();
        sb.append("Nickname: ")
                .append(TextUtils.isEmpty(u.szNickname) ? "(none)" : u.szNickname)
                .append("\nUsername: ")
                .append(TextUtils.isEmpty(u.szUsername) ? "(none)" : u.szUsername)
                .append("\nUser ID: ").append(u.nUserID);
        String status = "Online";
        int mode = u.nStatusMode & 0xFF;
        if ((mode & STATUSMODE_AWAY) != 0) {
            status = "Away";
        } else if ((mode & STATUSMODE_BUSY) != 0) {
            status = "Busy";
        } else if ((mode & STATUSMODE_QUESTION) != 0) {
            status = "Question";
        }
        sb.append("\nStatus: ").append(status);
        if (!TextUtils.isEmpty(u.szStatusMsg)) {
            sb.append("\nStatus message: ").append(u.szStatusMsg);
        }
        Channel ch = channels.get(u.nChannelID);
        String channelName = ch != null ? ch.szName
                : (u.nChannelID == 0 ? "None" : "#" + u.nChannelID);
        sb.append("\nChannel: ").append(channelName);
        if (!TextUtils.isEmpty(u.szClientName)) {
            sb.append("\nClient: ").append(u.szClientName);
        }
        boolean talking = (u.uUserState & 1) != 0;
        boolean muted = (u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0;
        sb.append("\nMicrophone: ").append(talking ? "Talking" : (muted ? "Muted" : "On"));
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(displayName(u) + (isMe ? " (you)" : ""))
                .setMessage(sb.toString())
                .setPositiveButton("Close", null);
        if (!isMe) {
            b.setNeutralButton("Message", (d, w) -> openPrivateWith(u));
        }
        b.show();
    }

    private Bitmap memberAvatar(User u, String rawName, boolean isMe) {
        String key = isMe ? "me" : "u:" + Avatars.safeName(u.szUsername == null ? rawName : u.szUsername);
        if (channelAvatars.containsKey(key)) {
            return channelAvatars.get(key);
        }
        Bitmap bmp = null;
        try {
            File f = isMe ? Avatars.profileFile(this)
                    : Avatars.avatarFile(this, u.szUsername == null ? rawName : u.szUsername);
            if (f.isFile()) {
                bmp = Avatars.decodeFile(f.getAbsolutePath());
            }
        } catch (Throwable ignored) {
        }
        channelAvatars.put(key, bmp);
        return bmp;
    }

    /** Tap a person in the channel list to open a private message, like Windows. */
    private void openPrivateWith(User u) {
        if (ttclient == null || u == null) {
            return;
        }
        privateTargetId = u.nUserID;
        if (privateTarget != null) {
            privateTarget.setText("To: " + displayName(u) + " \u25BE");
        }
        showTab(3);
    }

    private void joinChannel(Channel c) {
        if (ttclient == null || !loggedIn || c == null || c.nChannelID <= 0) {
            return;
        }
        if (c.nChannelID == myChannelId) {
            return;
        }
        if (hasPassword(c)) {
            final EditText input = new EditText(this);
            input.setHint("Channel password");
            input.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            new AlertDialog.Builder(this)
                    .setTitle("Join " + c.szName)
                    .setView(input)
                    .setPositiveButton("Join", (d, w) -> {
                        String pwd = input.getText().toString();
                        expandedChannels.add(c.nChannelID);
                        setStatus("Joining channel...");
                        ttclient.doJoinChannelByID(c.nChannelID, pwd);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
            expandedChannels.add(c.nChannelID);
            joinChannelById(c.nChannelID);
        }
    }

    private void rebuildVoiceGrid() {
        if (voiceGrid == null || ttclient == null) {
            return;
        }
        voiceGrid.removeAllViews();
        List<User> list = usersInChannel(myChannelId);
        if (myChannelId == 0 || list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No one is here\nJoin a channel to start talking");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24), dp(40), dp(24), dp(40));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.columnSpec = GridLayout.spec(0, 2);
            voiceGrid.addView(empty, lp);
            return;
        }
        int myId = ttclient.getMyUserID();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            User u = list.get(i);
            View tile = inflater.inflate(R.layout.item_voice_tile, null, false);
            TextView avatar = tile.findViewById(R.id.tileAvatar);
            TextView name = tile.findViewById(R.id.tileName);
            TextView status = tile.findViewById(R.id.tileStatus);
            TextView message = tile.findViewById(R.id.tileMessage);
            TextView mode = tile.findViewById(R.id.tileMode);

            boolean isMe = u.nUserID == myId;
            boolean talking = isMe && voiceOn;
            boolean mutedBySettings = !isMe && settings.isVoiceMuted(host, tcpPort, u.szUsername);
            Bitmap avatarBmp = null;
            if (isMe) {
                if (Avatars.hasProfile(this)) {
                    avatarBmp = Avatars.decodeFile(Avatars.profileFile(this).getAbsolutePath());
                }
            } else {
                File av = Avatars.avatarFile(this, u.szUsername);
                if (av.isFile()) {
                    avatarBmp = Avatars.decodeFile(av.getAbsolutePath());
                }
            }
            boolean userMuted = ((u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0
                    || mutedBySettings) && !isMe;
            boolean mutedUi = userMuted || (isMe && deafened);

            String label = displayName(u);
            avatar.setText(label.isEmpty() ? "?" : label.substring(0, 1).toUpperCase(Locale.ROOT));
            name.setText(label);
            name.setTextColor(isMe ? 0xFF00D4AA : 0xFFE0E0E0);

            if (talking) {
                tile.setBackgroundResource(R.drawable.bg_tile_talk);
                avatar.setBackgroundResource(R.drawable.bg_avatar_talk);
                avatar.setTextColor(0xFF00D4AA);
                status.setText("Speaking");
                status.setTextColor(0xFF00D4AA);
            } else if (mutedUi) {
                tile.setBackgroundResource(R.drawable.bg_tile_muted);
                avatar.setBackgroundResource(R.drawable.bg_avatar_muted);
                avatar.setTextColor(0xFFEA4335);
                status.setText("Muted");
                status.setTextColor(0xFFEA4335);
            } else {
                tile.setBackgroundResource(R.drawable.bg_tile_idle);
                avatar.setBackgroundResource(R.drawable.bg_avatar_idle);
                avatar.setTextColor(0xFF888888);
                status.setText("Online");
                status.setTextColor(0xFF888888);
            }

            if (avatarBmp != null) {
                avatar.setText("");
                avatar.setBackground(Avatars.circle(avatarBmp, dp(64)));
            }

            if (!TextUtils.isEmpty(u.szStatusMsg)) {
                message.setVisibility(View.VISIBLE);
                message.setText(u.szStatusMsg);
            } else {
                message.setVisibility(View.GONE);
            }

            int modeBits = u.nStatusMode & 0xFF;
            String modeText = "";
            if ((modeBits & STATUSMODE_AWAY) != 0) {
                modeText = "Away";
            } else if ((modeBits & STATUSMODE_BUSY) != 0) {
                modeText = "Busy";
            } else if ((modeBits & STATUSMODE_QUESTION) != 0) {
                modeText = "Question";
            }
            if (!modeText.isEmpty()) {
                mode.setVisibility(View.VISIBLE);
                mode.setText(modeText);
            } else {
                mode.setVisibility(View.GONE);
            }

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.columnSpec = GridLayout.spec(i % 2, 1f);
            lp.rowSpec = GridLayout.spec(i / 2);
            int m = dp(4);
            lp.setMargins(m, m, m, m);
            voiceGrid.addView(tile, lp);
        }
    }

    // ---- TeamTalk connection flow ----

    private void joinConfiguredChannel() {
        int chanId = 0;
        if (!TextUtils.isEmpty(channelPath)) {
            chanId = ttclient.getChannelIDFromPath(channelPath);
        }
        if (chanId <= 0) {
            chanId = ttclient.getRootChannelID();
        }
        if (chanId <= 0) {
            setStatus("No channel found");
            return;
        }
        ttclient.doJoinChannelByID(chanId, "");
    }

    private void joinChannelById(int channelId) {
        if (ttclient == null || !loggedIn || channelId <= 0 || channelId == myChannelId) {
            return;
        }
        setStatus("Joining channel...");
        ttclient.doJoinChannelByID(channelId, "");
    }

    // ---- Profile picture sharing (ColliderTalk protocol: "CTPFP|" custom messages) ----

    private boolean isColliderTalkClient(User u) {
        String n = u.szClientName == null ? "" : u.szClientName.trim().toLowerCase(Locale.ROOT);
        return n.startsWith("collidertalk") && !n.contains("monitor");
    }

    private static String md5Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "00000000";
        }
    }

    private void sendProfilePicture(boolean force) {
        if (ttclient == null || !loggedIn || !settings.shareProfilePicture) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && now - lastPfpSent < 5000) {
            return;
        }
        lastPfpSent = now;
        try {
            File f = Avatars.profileFile(this);
            if (!f.isFile()) {
                return;
            }
            Bitmap src = Avatars.decodeFile(f.getAbsolutePath());
            if (src == null) {
                return;
            }
            Bitmap scaled = Bitmap.createScaledBitmap(src, 192, 192, true);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, bos);
            byte[] data = bos.toByteArray();
            String b64 = Base64.encodeToString(data, Base64.NO_WRAP);
            String digest = md5Hex(data).substring(0, 8);
            int total = Math.max(1, (b64.length() + PFP_CHUNK - 1) / PFP_CHUNK);
            int myId = ttclient.getMyUserID();
            for (User u : users.values()) {
                if (u.nUserID == myId || !isColliderTalkClient(u)) {
                    continue;
                }
                for (int i = 0; i < total; i++) {
                    String chunk = b64.substring(i * PFP_CHUNK,
                            Math.min(b64.length(), (i + 1) * PFP_CHUNK));
                    TextMessage m = new TextMessage();
                    m.nMsgType = TextMsgType.MSGTYPE_CUSTOM;
                    m.nToUserID = u.nUserID;
                    m.szMessage = PFP_PREFIX + digest + "|" + (i + 1) + "/" + total + "|" + chunk;
                    ttclient.doTextMessage(m);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleProfileChunk(TextMessage msg, String raw) {
        try {
            String rest = raw.substring(PFP_PREFIX.length());
            String[] p = rest.split("\\|", 3);
            if (p.length < 3) {
                return;
            }
            String[] seq = p[1].split("/");
            if (seq.length < 2) {
                return;
            }
            int idx = Integer.parseInt(seq[0]);
            int total = Integer.parseInt(seq[1]);
            if (total < 1 || total > 200 || idx < 1 || idx > total) {
                return;
            }
            String key = msg.nFromUserID + "|" + p[0];
            Map<Integer, String> parts = pfpParts.get(key);
            if (parts == null) {
                parts = new HashMap<>();
                pfpParts.put(key, parts);
            }
            parts.put(idx, p[2]);
            if (parts.size() < total) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= total; i++) {
                String part = parts.get(i);
                if (part == null) {
                    return;
                }
                sb.append(part);
            }
            pfpParts.remove(key);
            byte[] data = Base64.decode(sb.toString(), Base64.DEFAULT);
            User u = users.get(msg.nFromUserID);
            String username = u != null ? u.szUsername : msg.szFromUsername;
            if (!TextUtils.isEmpty(username) && Avatars.saveAvatar(this, username, data)) {
                rebuildVoiceGrid();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---- TeamTalk event callbacks (called on the main thread by pollEvents) ----

    @Override
    public void onConnectSuccess() {
        setStatus("Connected. Logging in...");
        String nick = settings.displayName != null ? settings.displayName.trim() : "";
        if (TextUtils.isEmpty(nick)) {
            nick = !TextUtils.isEmpty(nickname) ? nickname : "ColliderTalk";
        }
        int cmdid = ttclient.doLoginEx(nick, username, password, "ColliderTalk");
        if (cmdid < 0) {
            setStatus("Login could not start");
        } else {
            CallService.start(this, serverLabel);
        }
    }

    @Override
    public void onConnectFailed() {
        setStatus("Connect failed");
        appendChat("[error] Connect failed");
    }

    @Override
    public void onConnectionLost() {
        stopVoice();
        closeAudio();
        loggedIn = false;
        myChannelId = 0;
        users.clear();
        channels.clear();
        rebuildAll();
        appendChat("[error] Connection lost");
        playSound("connection_lost", "connection_lost");
        if (settings.reconnect && !isFinishing() && !reconnecting) {
            reconnecting = true;
            setStatus("Connection lost. Reconnecting...");
            handler.postDelayed(reconnectRunnable, 3000);
        }
    }

    @Override
    public void onCmdMyselfLoggedIn(int myUserId, UserAccount account) {
        loggedIn = true;
        CallService.update(this, serverLabel);
        appendChat("[status] Logged in");
        playSound("login", "login");
        speakEvent("Connected to server");
        try {
            ttclient.doChangeStatus(settings.statusMode,
                    settings.statusMessage == null ? "" : settings.statusMessage);
        } catch (Throwable ignored) {
        }
        sendProfilePicture(false);
        if (settings.autoJoinChannel) {
            joinConfiguredChannel();
        } else {
            setStatus("Logged in. Tap a channel to join.");
        }
    }

    @Override
    public void onCmdMyselfLoggedOut() {
        loggedIn = false;
        CallService.stop(this);
        setStatus("Logged out");
        playSound("logout", "logout");
    }

    @Override
    public void onCmdUserLoggedIn(User user) {
        users.put(user.nUserID, user);
        applyUserMutes();
        if (loggedIn && user.nUserID != ttclient.getMyUserID()) {
            sendProfilePicture(false);
        }
        rebuildAll();
    }

    @Override
    public void onCmdUserLoggedOut(User user) {
        users.remove(user.nUserID);
        if (user.nUserID == privateTargetId) {
            privateTargetId = -1;
            if (privateTarget != null) {
                privateTarget.setText("To: Select user \u25BE");
            }
        }
        rebuildAll();
    }

    @Override
    public void onCmdUserUpdate(User user) {
        users.put(user.nUserID, user);
        rebuildAll();
    }

    @Override
    public void onCmdUserJoinedChannel(User user) {
        users.put(user.nUserID, user);
        boolean me = user.nUserID == ttclient.getMyUserID();
        if (me) {
            myChannelId = user.nChannelID;
            setStatus("");
            initAudioDevices();
            applyOutputSettings();
            if (settings.deafen && !deafened) {
                deafened = true;
                ttclient.setSoundOutputMute(true);
                updateDeafenButton();
            }
            if (!autoMicDone) {
                autoMicDone = true;
                if (settings.micEnabled && !deafened && !voiceOn
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
                    startVoice();
                }
            }
            Channel c = channels.get(myChannelId);
            String chName = c != null ? c.szName : ("#" + myChannelId);
            appendChat("[status] Joined channel " + chName);
        } else if (myChannelId != 0 && user.nChannelID == myChannelId) {
            appendChat("[status] " + displayName(user) + " joined the channel");
            playSound("join_channel", "user_joined");
            speakEvent(displayName(user) + " joined the channel");
            if (isColliderTalkClient(user)) {
                sendProfilePicture(true);
            }
        }
        applyUserMutes();
        rebuildAll();
    }

    @Override
    public void onCmdUserLeftChannel(int channelId, User user) {
        users.put(user.nUserID, user);
        if (user.nUserID == ttclient.getMyUserID()) {
            myChannelId = 0;
        } else if (channelId == myChannelId) {
            appendChat("[status] " + displayName(user) + " left the channel");
            playSound("leave_channel", "user_left");
            speakEvent(displayName(user) + " left the channel");
        }
        rebuildAll();
    }

    @Override
    public void onCmdUserTextMessage(TextMessage msg) {
        if (msg == null || msg.szMessage == null) {
            return;
        }
        if (msg.szMessage.startsWith(PFP_PREFIX)) {
            handleProfileChunk(msg, msg.szMessage);
            return;
        }
        String name;
        if (msg.nFromUserID == ttclient.getMyUserID()) {
            name = "You";
        } else {
            User u = users.get(msg.nFromUserID);
            name = u != null ? displayName(u)
                    : (!TextUtils.isEmpty(msg.szFromUsername) ? msg.szFromUsername : "#" + msg.nFromUserID);
        }
        if (msg.nMsgType == TextMsgType.MSGTYPE_USER) {
            appendPrivate("[private] " + name + ": " + msg.szMessage);
            playSound("private_message", "private_message");
            speakEvent("Private message from " + name);
        } else {
            appendChat(name + ": " + msg.szMessage);
            if (msg.nFromUserID != ttclient.getMyUserID()) {
                playSound("channel_message", "channel_message");
            }
        }
    }

    @Override
    public void onCmdChannelNew(Channel channel) {
        channels.put(channel.nChannelID, channel);
        rebuildChannelList();
    }

    @Override
    public void onCmdChannelUpdate(Channel channel) {
        channels.put(channel.nChannelID, channel);
        rebuildChannelList();
    }

    @Override
    public void onCmdChannelRemove(Channel channel) {
        channels.remove(channel.nChannelID);
        rebuildChannelList();
    }

    @Override
    public void onCmdError(int cmdId, ClientErrorMsg errmsg) {
        String text = errmsg != null && errmsg.szErrorMsg != null ? errmsg.szErrorMsg : "unknown error";
        appendChat("[error] " + text);
        if (!loggedIn) {
            setStatus("Server error: " + text);
        }
    }

    @Override
    public void onUserStateChange(User user) {
        users.put(user.nUserID, user);
        rebuildAll();
    }
}
