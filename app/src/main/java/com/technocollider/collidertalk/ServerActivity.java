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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
import dk.bearware.ChannelType;
import dk.bearware.ClientErrorMsg;
import dk.bearware.ClientFlag;
import dk.bearware.SoundDeviceConstants;
import dk.bearware.SoundDeviceEffects;
import dk.bearware.SoundLevel;
import dk.bearware.StreamType;
import dk.bearware.Subscription;
import dk.bearware.TeamTalk5;
import dk.bearware.TeamTalkBase;
import dk.bearware.TextMessage;
import dk.bearware.TextMsgType;
import dk.bearware.User;
import dk.bearware.UserAccount;
import dk.bearware.UserRight;
import dk.bearware.UserState;
import dk.bearware.UserType;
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
    private final Set<Integer> selectedForMove = new HashSet<>();
    private final Map<Integer, Long> pfpSentAt = new HashMap<>();
    private int myUserType = UserType.USERTYPE_NONE;
    private int myUserRights = 0;
    private static final int[] MEMBER_AVATAR_COLORS = {
            0xFF5865F2, 0xFF3BA55D, 0xFFFAA81A, 0xFFED4245,
            0xFFEB459E, 0xFF00B0F4, 0xFF9B59B6, 0xFF1ABC9C
    };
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
        row.setOnLongClickListener(v -> {
            showChannelOptions(c);
            return true;
        });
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

        row.setOnLongClickListener(v -> {
            showUserOptions(u);
            return true;
        });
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
                .append("\nUser ID: ").append(u.nUserID)
                .append("\nIP Address: ")
                .append(TextUtils.isEmpty(u.szIPAddress) ? "(none)" : u.szIPAddress);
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

    // ---- Channel and user long-press options (ported from the Windows client) ----

    private void noPermission() {
        Toast.makeText(this, "You do not have permission for this action.",
                Toast.LENGTH_SHORT).show();
        appendChat("[error] You do not have permission for this action.");
    }

    private boolean canModifyChannel(int chId) {
        if (myUserType == UserType.USERTYPE_ADMIN) {
            return true;
        }
        if ((myUserRights & (UserRight.USERRIGHT_CREATE_TEMPORARY_CHANNEL
                | UserRight.USERRIGHT_MODIFY_CHANNELS)) != 0) {
            return true;
        }
        try {
            int myId = ttclient == null ? 0 : ttclient.getMyUserID();
            if (myId > 0 && chId > 0 && ttclient.isChannelOperator(myId, chId)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean canModerate(User u) {
        if (myUserType == UserType.USERTYPE_ADMIN) {
            return true;
        }
        if ((myUserRights & (UserRight.USERRIGHT_KICK_USERS
                | UserRight.USERRIGHT_BAN_USERS)) != 0) {
            return true;
        }
        try {
            int myId = ttclient == null ? 0 : ttclient.getMyUserID();
            int chId = u != null && u.nChannelID != 0 ? u.nChannelID : myChannelId;
            if (myId > 0 && chId > 0 && ttclient.isChannelOperator(myId, chId)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Windows channel options menu: Join, New, Properties, Delete (and Move Here). */
    private void showChannelOptions(Channel c) {
        if (ttclient == null || c == null) {
            return;
        }
        final List<String> items = new ArrayList<>();
        items.add("Join Channel");
        items.add("New Channel");
        items.add("Channel Properties");
        items.add("Delete Channel");
        if (!selectedForMove.isEmpty()) {
            items.add("Move Here");
        }
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(c.szName)
                .setItems(arr, (d, which) -> {
                    String choice = arr[which];
                    if ("Join Channel".equals(choice)) {
                        joinChannel(c);
                    } else if ("New Channel".equals(choice)) {
                        if (!canModifyChannel(c.nChannelID)) {
                            noPermission();
                            return;
                        }
                        promptNewChannel(c);
                    } else if ("Channel Properties".equals(choice)) {
                        if (!canModifyChannel(c.nChannelID)) {
                            noPermission();
                            return;
                        }
                        showChannelProperties(c.nChannelID);
                    } else if ("Delete Channel".equals(choice)) {
                        if (!canModifyChannel(c.nChannelID)) {
                            noPermission();
                            return;
                        }
                        confirmDeleteChannel(c);
                    } else if ("Move Here".equals(choice)) {
                        moveSelectedHere(c.nChannelID);
                    }
                })
                .show();
    }

    private void promptNewChannel(Channel parent) {
        final EditText input = new EditText(this);
        input.setHint("Channel name");
        new AlertDialog.Builder(this)
                .setTitle("New Channel")
                .setMessage("New channel under " + parent.szName + ".")
                .setView(input)
                .setPositiveButton("Create", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    try {
                        Channel ch = new Channel();
                        ch.nParentID = parent.nChannelID;
                        ch.szName = name;
                        ttclient.doMakeChannel(ch);
                        appendChat("[channels] Channel created.");
                    } catch (Throwable t) {
                        Toast.makeText(this, "Could not create the channel.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showChannelProperties(int chId) {
        Channel ch = new Channel();
        try {
            if (!ttclient.getChannel(chId, ch)) {
                Toast.makeText(this, "Could not load channel properties.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Could not load channel properties.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean hadPassword = hasPassword(ch);
        int pad = dp(16);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        final EditText nameEd = new EditText(this);
        nameEd.setHint("Channel name");
        nameEd.setText(ch.szName == null ? "" : ch.szName);
        box.addView(nameEd);

        final EditText topicEd = new EditText(this);
        topicEd.setHint("Topic");
        topicEd.setText(ch.szTopic == null ? "" : ch.szTopic);
        box.addView(topicEd);

        final EditText pwEd = new EditText(this);
        pwEd.setHint("Leave blank to keep the current password");
        pwEd.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pwEd);

        final CheckBox removePw = new CheckBox(this);
        removePw.setText("Remove password");
        removePw.setVisibility(hadPassword ? View.VISIBLE : View.GONE);
        box.addView(removePw);

        final EditText maxEd = new EditText(this);
        maxEd.setHint("Maximum users (0 = no limit)");
        maxEd.setInputType(InputType.TYPE_CLASS_NUMBER);
        maxEd.setText(String.valueOf(ch.nMaxUsers));
        box.addView(maxEd);

        final CheckBox perm = new CheckBox(this);
        perm.setText("Permanent Channel");
        perm.setChecked((ch.uChannelType & ChannelType.CHANNEL_PERMANENT) != 0);
        box.addView(perm);

        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Channel Properties")
                .setView(scroll)
                .setPositiveButton("Save Changes", (d, w) -> {
                    String name = nameEd.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Channel name is required.",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        Channel cur = new Channel();
                        if (!ttclient.getChannel(chId, cur)) {
                            Toast.makeText(this, "Could not update channel properties.",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        cur.szName = name;
                        cur.szTopic = topicEd.getText().toString();
                        int max = 0;
                        try {
                            max = Integer.parseInt(maxEd.getText().toString().trim());
                        } catch (Exception ignored) {
                        }
                        cur.nMaxUsers = Math.max(0, max);
                        if (removePw.isChecked()) {
                            cur.szPassword = "";
                            cur.bPassword = false;
                        } else {
                            String pw = pwEd.getText().toString();
                            if (!pw.isEmpty()) {
                                cur.szPassword = pw;
                                cur.bPassword = true;
                            }
                        }
                        if (perm.isChecked()) {
                            cur.uChannelType |= ChannelType.CHANNEL_PERMANENT;
                        } else {
                            cur.uChannelType &= ~ChannelType.CHANNEL_PERMANENT;
                        }
                        ttclient.doUpdateChannel(cur);
                        appendChat("[channels] Channel changes requested.");
                    } catch (Throwable t) {
                        Toast.makeText(this, "Could not update channel properties.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteChannel(Channel c) {
        new AlertDialog.Builder(this)
                .setTitle("Delete Channel")
                .setMessage("Delete channel \"" + c.szName + "\"?")
                .setPositiveButton("Yes", (d, w) -> {
                    try {
                        ttclient.doRemoveChannel(c.nChannelID);
                        appendChat("[channels] Channel deleted.");
                    } catch (Throwable t) {
                        appendChat("[error] Could not delete channel.");
                    }
                })
                .setNegativeButton("No", null)
                .show();
    }

    private void moveSelectedHere(int chId) {
        int count = selectedForMove.size();
        try {
            for (int uid : new ArrayList<>(selectedForMove)) {
                ttclient.doMoveUser(uid, chId);
            }
        } catch (Throwable ignored) {
        }
        selectedForMove.clear();
        appendChat("[channels] Moved " + count + " user(s).");
        rebuildAll();
    }

    /** Windows user options menu (right-click on a person). */
    private void showUserOptions(User u) {
        if (u == null || ttclient == null) {
            return;
        }
        final boolean isMe = u.nUserID == ttclient.getMyUserID();
        final List<String> items = new ArrayList<>();
        if (!isMe) {
            items.add(selectedForMove.contains(u.nUserID)
                    ? "Select for Move  \u2713" : "Select for Move");
        }
        items.add("User Information");
        items.add("Message");
        items.add("Volume");
        items.add("Mute");
        if (!isMe) {
            items.add("Subscriptions");
            items.add("Transmission Control");
            items.add("Kick");
        }
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(displayName(u))
                .setItems(arr, (d, which) -> {
                    String choice = arr[which];
                    if (choice.startsWith("Select for Move")) {
                        if (!selectedForMove.remove(u.nUserID)) {
                            selectedForMove.add(u.nUserID);
                        }
                        appendChat(selectedForMove.contains(u.nUserID)
                                ? "[move] " + displayName(u) + " selected for move"
                                : "[move] " + displayName(u) + " removed from move selection");
                        rebuildChannelList();
                    } else if ("User Information".equals(choice)) {
                        showUserProperties(u);
                    } else if ("Message".equals(choice)) {
                        if (!isMe) {
                            openPrivateWith(u);
                        }
                    } else if ("Volume".equals(choice)) {
                        showUserVolume(u, false);
                    } else if ("Mute".equals(choice)) {
                        showUserMuteMenu(u, isMe);
                    } else if ("Subscriptions".equals(choice)) {
                        if (!isMe) {
                            showUserSubscriptions(u);
                        }
                    } else if ("Transmission Control".equals(choice)) {
                        if (!isMe) {
                            showTransmissionControl(u);
                        }
                    } else if ("Kick".equals(choice)) {
                        if (!isMe) {
                            showUserKickMenu(u);
                        }
                    }
                })
                .show();
    }

    private void showUserMuteMenu(User u, boolean isMe) {
        final boolean voiceMuted = isMe
                ? (u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0
                : settings.isVoiceMuted(host, tcpPort, u.szUsername);
        final boolean mediaMuted = isMe
                ? (u.uUserState & UserState.USERSTATE_MUTE_MEDIAFILE) != 0
                : settings.isMediaMuted(host, tcpPort, u.szUsername);
        String[] labels = {
                (voiceMuted ? "\u2713 " : "") + "Mute Voice",
                (mediaMuted ? "\u2713 " : "") + "Mute Media File"
        };
        new AlertDialog.Builder(this)
                .setTitle("Mute \u2014 " + displayName(u))
                .setItems(labels, (d, which) -> {
                    try {
                        if (which == 0) {
                            boolean muted = !voiceMuted;
                            ttclient.setUserMute(u.nUserID, StreamType.STREAMTYPE_VOICE, muted);
                            settings.setVoiceMuted(host, tcpPort, u.szUsername, muted);
                            appendChat(muted ? "[audio] Voice muted for " + displayName(u)
                                    : "[audio] Voice unmuted for " + displayName(u));
                        } else {
                            boolean muted = !mediaMuted;
                            ttclient.setUserMute(u.nUserID,
                                    StreamType.STREAMTYPE_MEDIAFILE_AUDIO, muted);
                            settings.setMediaMuted(host, tcpPort, u.szUsername, muted);
                            appendChat(muted ? "[audio] Media file muted for " + displayName(u)
                                    : "[audio] Media file unmuted for " + displayName(u));
                        }
                    } catch (Throwable ignored) {
                    }
                    rebuildAll();
                })
                .show();
    }

    private static int volumePercent(int raw) {
        try {
            if (raw <= 0) {
                return 0;
            }
            double pct = Math.log((raw + 50) / 82.832) / 0.0508 + 0.5;
            return Math.max(0, Math.min(100, (int) pct));
        } catch (Throwable t) {
            return 50;
        }
    }

    private static int volumeRaw(int pct) {
        try {
            double p = Math.max(0, Math.min(100, pct));
            if (p <= 0) {
                return 0;
            }
            int raw = (int) (82.832 * Math.exp(0.0508 * p) - 50);
            return Math.max(0, Math.min(SoundLevel.SOUND_VOLUME_MAX, raw));
        } catch (Throwable t) {
            return SoundLevel.SOUND_VOLUME_DEFAULT;
        }
    }

    /** Windows Volume dialog: voice and media volume, stereo mute, Default/OK/Cancel. */
    private void showUserVolume(User u, boolean defaults) {
        User fresh = u;
        try {
            User live = new User();
            if (ttclient.getUser(u.nUserID, live)) {
                fresh = live;
            }
        } catch (Throwable ignored) {
        }
        final int uid = u.nUserID;
        int pad = dp(16);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        final int defPct = volumePercent(SoundLevel.SOUND_VOLUME_DEFAULT);
        int voicePct = defaults ? defPct : volumePercent(fresh.nVolumeVoice);
        int mediaPct = defaults ? defPct : volumePercent(fresh.nVolumeMediaFile);
        boolean voiceL = !defaults && fresh.stereoPlaybackVoice != null
                && fresh.stereoPlaybackVoice.length > 0 && !fresh.stereoPlaybackVoice[0];
        boolean voiceR = !defaults && fresh.stereoPlaybackVoice != null
                && fresh.stereoPlaybackVoice.length > 1 && !fresh.stereoPlaybackVoice[1];
        boolean mediaL = !defaults && fresh.stereoPlaybackMediaFile != null
                && fresh.stereoPlaybackMediaFile.length > 0 && !fresh.stereoPlaybackMediaFile[0];
        boolean mediaR = !defaults && fresh.stereoPlaybackMediaFile != null
                && fresh.stereoPlaybackMediaFile.length > 1 && !fresh.stereoPlaybackMediaFile[1];

        TextView voiceTitle = new TextView(this);
        voiceTitle.setText("Voice Volume Settings");
        voiceTitle.setTextColor(0xFF00D4AA);
        voiceTitle.setTypeface(null, Typeface.BOLD);
        box.addView(voiceTitle);

        final TextView voiceLabel = new TextView(this);
        voiceLabel.setText(voicePct + "%");
        final SeekBar voiceSeek = new SeekBar(this);
        voiceSeek.setMax(100);
        voiceSeek.setProgress(voicePct);
        voiceSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                voiceLabel.setText(progress + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        box.addView(voiceSeek);
        box.addView(voiceLabel);
        final CheckBox voiceMl = new CheckBox(this);
        voiceMl.setText("Mute left");
        voiceMl.setChecked(voiceL);
        box.addView(voiceMl);
        final CheckBox voiceMr = new CheckBox(this);
        voiceMr.setText("Mute right");
        voiceMr.setChecked(voiceR);
        box.addView(voiceMr);

        TextView mediaTitle = new TextView(this);
        mediaTitle.setText("Media File Volume Settings");
        mediaTitle.setTextColor(0xFF00D4AA);
        mediaTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(12);
        box.addView(mediaTitle, tlp);

        final TextView mediaLabel = new TextView(this);
        mediaLabel.setText(mediaPct + "%");
        final SeekBar mediaSeek = new SeekBar(this);
        mediaSeek.setMax(100);
        mediaSeek.setProgress(mediaPct);
        mediaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                mediaLabel.setText(progress + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        box.addView(mediaSeek);
        box.addView(mediaLabel);
        final CheckBox mediaMl = new CheckBox(this);
        mediaMl.setText("Mute left");
        mediaMl.setChecked(mediaL);
        box.addView(mediaMl);
        final CheckBox mediaMr = new CheckBox(this);
        mediaMr.setText("Mute right");
        mediaMr.setChecked(mediaR);
        box.addView(mediaMr);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Volume \u2014 " + displayName(u))
                .setView(scroll)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        ttclient.setUserVolume(uid, StreamType.STREAMTYPE_VOICE,
                                volumeRaw(voiceSeek.getProgress()));
                        ttclient.setUserVolume(uid, StreamType.STREAMTYPE_MEDIAFILE_AUDIO,
                                volumeRaw(mediaSeek.getProgress()));
                        ttclient.setUserStereo(uid, StreamType.STREAMTYPE_VOICE,
                                !voiceMl.isChecked(), !voiceMr.isChecked());
                        ttclient.setUserStereo(uid, StreamType.STREAMTYPE_MEDIAFILE_AUDIO,
                                !mediaMl.isChecked(), !mediaMr.isChecked());
                    } catch (Throwable ignored) {
                    }
                })
                .setNeutralButton("Default", (d, w) -> showUserVolume(u, true))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static final int[] SUBSCRIPTION_BITS = {
            Subscription.SUBSCRIBE_USER_MSG, Subscription.SUBSCRIBE_CHANNEL_MSG,
            Subscription.SUBSCRIBE_BROADCAST_MSG, Subscription.SUBSCRIBE_VOICE,
            Subscription.SUBSCRIBE_VIDEOCAPTURE, Subscription.SUBSCRIBE_DESKTOP,
            Subscription.SUBSCRIBE_MEDIAFILE
    };
    private static final String[] SUBSCRIPTION_NAMES = {
            "User Messages", "Channel Messages", "Broadcast Messages", "Voice",
            "Video Webcam", "Desktop Streams", "Media Files"
    };

    private void showUserSubscriptions(User u) {
        final int oldMask = settings.userSubscriptionMask(host, tcpPort, u.szUsername);
        final boolean[] checked = new boolean[SUBSCRIPTION_BITS.length];
        for (int i = 0; i < SUBSCRIPTION_BITS.length; i++) {
            checked[i] = (oldMask & SUBSCRIPTION_BITS[i]) != 0;
        }
        new AlertDialog.Builder(this)
                .setTitle("Subscriptions \u2014 " + displayName(u))
                .setMultiChoiceItems(SUBSCRIPTION_NAMES, checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("OK", (d, w) -> {
                    int newMask = oldMask & ~SettingsStore.SUBSCRIBE_ALL;
                    for (int i = 0; i < SUBSCRIPTION_BITS.length; i++) {
                        if (checked[i]) {
                            newMask |= SUBSCRIPTION_BITS[i];
                        }
                    }
                    // Keep the receive bits not shown in the menu.
                    newMask |= oldMask & (Subscription.SUBSCRIBE_CUSTOM_MSG
                            | Subscription.SUBSCRIBE_DESKTOPINPUT);
                    settings.setUserSubscriptionMask(host, tcpPort, u.szUsername,
                            newMask | 0);
                    for (int i = 0; i < SUBSCRIPTION_BITS.length; i++) {
                        boolean was = (oldMask & SUBSCRIPTION_BITS[i]) != 0;
                        if (checked[i] != was) {
                            try {
                                if (checked[i]) {
                                    ttclient.doSubscribe(u.nUserID, SUBSCRIPTION_BITS[i]);
                                } else {
                                    ttclient.doUnsubscribe(u.nUserID, SUBSCRIPTION_BITS[i]);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    appendChat("[subs] Subscriptions updated for " + displayName(u));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyUserSubscriptions(User u) {
        if (ttclient == null || u == null) {
            return;
        }
        try {
            if (u.nUserID == ttclient.getMyUserID()) {
                return;
            }
            int mask = settings.userSubscriptionMask(host, tcpPort, u.szUsername);
            int disabled = SettingsStore.SUBSCRIBE_ALL & ~mask;
            if (disabled != 0) {
                ttclient.doUnsubscribe(u.nUserID, disabled);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isUserTransmitAllowed(Channel c, int uid, int streamType) {
        boolean classroom = (c.uChannelType & ChannelType.CHANNEL_CLASSROOM) != 0;
        int n = c.transmitUsers.length;
        for (int i = 0; i < n; i++) {
            if (c.transmitUsers[i][0] == uid
                    && (c.transmitUsers[i][1] & streamType) == streamType) {
                return classroom;
            }
        }
        return !classroom;
    }

    private static void setUserTransmitAllowed(Channel c, int uid, int streamType, boolean allow) {
        int n = c.transmitUsers.length;
        boolean classroom = (c.uChannelType & ChannelType.CHANNEL_CLASSROOM) != 0;
        boolean clear = classroom ? !allow : allow;
        if (clear) {
            for (int i = 0; i < n; i++) {
                if (c.transmitUsers[i][0] == uid) {
                    int newMask = c.transmitUsers[i][1] & ~streamType;
                    c.transmitUsers[i][1] = newMask;
                    if (newMask == 0) {
                        for (int j = i; j < n - 1; j++) {
                            c.transmitUsers[j][0] = c.transmitUsers[j + 1][0];
                            c.transmitUsers[j][1] = c.transmitUsers[j + 1][1];
                        }
                        c.transmitUsers[n - 1][0] = 0;
                        c.transmitUsers[n - 1][1] = 0;
                    }
                    break;
                }
            }
        } else {
            boolean found = false;
            int free = -1;
            for (int i = 0; i < n; i++) {
                if (c.transmitUsers[i][0] == uid) {
                    c.transmitUsers[i][1] |= streamType;
                    found = true;
                    break;
                }
                if (c.transmitUsers[i][0] == 0 && free < 0) {
                    free = i;
                }
            }
            if (!found && free >= 0) {
                c.transmitUsers[free][0] = uid;
                c.transmitUsers[free][1] = streamType;
            }
        }
    }

    /** Windows Transmission Control: allow or block a user's streams in one channel. */
    private void showTransmissionControl(User u) {
        final int chId = u.nChannelID != 0 ? u.nChannelID : myChannelId;
        Channel ch = channels.get(chId);
        if (ch == null) {
            try {
                Channel live = new Channel();
                if (ttclient.getChannel(chId, live)) {
                    ch = live;
                }
            } catch (Throwable ignored) {
            }
        }
        if (ch == null) {
            Toast.makeText(this, "Could not load the channel.", Toast.LENGTH_SHORT).show();
            return;
        }
        final int[] streams = {
                StreamType.STREAMTYPE_VOICE, StreamType.STREAMTYPE_VIDEOCAPTURE,
                StreamType.STREAMTYPE_DESKTOP, StreamType.STREAMTYPE_MEDIAFILE,
                StreamType.STREAMTYPE_CHANNELMSG
        };
        final String[] names = {
                "Allow Voice", "Allow Video", "Allow Desktop",
                "Allow Media Files", "Allow Channel Text Messages"
        };
        final boolean[] original = new boolean[streams.length];
        final boolean[] checked = new boolean[streams.length];
        for (int i = 0; i < streams.length; i++) {
            original[i] = isUserTransmitAllowed(ch, u.nUserID, streams[i]);
            checked[i] = original[i];
        }
        new AlertDialog.Builder(this)
                .setTitle("Transmission Control")
                .setMessage("Allow " + displayName(u) + " to transmit in "
                        + (ch.szName == null ? "this channel" : ch.szName) + ".")
                .setMultiChoiceItems(names, checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save Changes", (d, w) -> {
                    try {
                        Channel fresh = new Channel();
                        if (!ttclient.getChannel(chId, fresh)) {
                            Toast.makeText(this, "Could not load the channel.",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        int changed = 0;
                        for (int i = 0; i < streams.length; i++) {
                            if (checked[i] != original[i]) {
                                setUserTransmitAllowed(fresh, u.nUserID, streams[i], checked[i]);
                                changed++;
                            }
                        }
                        if (changed > 0) {
                            ttclient.doUpdateChannel(fresh);
                            appendChat("[channels] Transmission changes requested for "
                                    + displayName(u) + ".");
                        } else {
                            appendChat("[channels] No transmission changes.");
                        }
                    } catch (Throwable t) {
                        Toast.makeText(this, "Could not change transmission control.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Windows Kick menu: channel/server, with or without a ban. */
    private void showUserKickMenu(User u) {
        final boolean allowed = canModerate(u);
        String[] items = {
                "Kick From Channel", "Kick and Ban From Channel",
                "Kick From Server", "Kick and Ban From Server"
        };
        new AlertDialog.Builder(this)
                .setTitle("Kick \u2014 " + displayName(u))
                .setItems(items, (d, which) -> {
                    if (!allowed) {
                        noPermission();
                        return;
                    }
                    int chId = u.nChannelID != 0 ? u.nChannelID : myChannelId;
                    String name = displayName(u);
                    try {
                        if (which == 0) {
                            ttclient.doKickUser(u.nUserID, chId);
                            appendChat("[mod] Kicked " + name + " from channel.");
                        } else if (which == 1) {
                            ttclient.doBanUser(u.nUserID, chId);
                            ttclient.doKickUser(u.nUserID, chId);
                            appendChat("[mod] Kicked and banned " + name + " from channel.");
                        } else if (which == 2) {
                            ttclient.doKickUser(u.nUserID, 0);
                            appendChat("[mod] Kicked " + name + " from server.");
                        } else {
                            ttclient.doBanUser(u.nUserID, 0);
                            ttclient.doKickUser(u.nUserID, 0);
                            appendChat("[mod] Kicked and banned " + name + " from server.");
                        }
                    } catch (Throwable t) {
                        Toast.makeText(this, "Kick failed.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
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

    /** Sends my profile picture to every other ColliderTalk user on the server. */
    private void sendProfilePicture(boolean force) {
        if (ttclient == null || !loggedIn || !settings.shareProfilePicture) {
            return;
        }
        int myId = ttclient.getMyUserID();
        List<User> targets = new ArrayList<>(users.values());
        for (User u : targets) {
            if (u.nUserID != myId && isColliderTalkClient(u)) {
                sendProfilePictureTo(u, force);
            }
        }
    }

    /** Sends my profile picture to one ColliderTalk user, like the Windows client. */
    private void sendProfilePictureTo(User target, boolean force) {
        if (ttclient == null || !loggedIn || !settings.shareProfilePicture || target == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = pfpSentAt.get(target.nUserID);
        if (!force && last != null && now - last < 5000) {
            return;
        }
        pfpSentAt.put(target.nUserID, now);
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
            for (int i = 0; i < total; i++) {
                String chunk = b64.substring(i * PFP_CHUNK,
                        Math.min(b64.length(), (i + 1) * PFP_CHUNK));
                TextMessage m = new TextMessage();
                m.nMsgType = TextMsgType.MSGTYPE_CUSTOM;
                m.nToUserID = target.nUserID;
                m.szMessage = PFP_PREFIX + digest + "|" + (i + 1) + "/" + total + "|" + chunk;
                ttclient.doTextMessage(m);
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
        if (account != null) {
            myUserType = account.uUserType;
            myUserRights = account.uUserRights;
        }
        CallService.update(this, serverLabel);
        appendChat("[status] Logged in");
        playSound("login", "login");
        speakEvent("Connected to server");
        try {
            ttclient.doChangeStatus(settings.statusMode,
                    settings.statusMessage == null ? "" : settings.statusMessage);
        } catch (Throwable ignored) {
        }
        sendProfilePicture(true);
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
        applyUserSubscriptions(user);
        if (loggedIn && user.nUserID != ttclient.getMyUserID()
                && isColliderTalkClient(user)) {
            sendProfilePictureTo(user, true);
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
            // Windows sends the avatar again when you enter a channel.
            sendProfilePicture(true);
        } else if (myChannelId != 0 && user.nChannelID == myChannelId) {
            appendChat("[status] " + displayName(user) + " joined the channel");
            playSound("join_channel", "user_joined");
            speakEvent(displayName(user) + " joined the channel");
            if (isColliderTalkClient(user)) {
                sendProfilePictureTo(user, true);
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
