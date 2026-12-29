package com.technocollider.collidertalk;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.util.DisplayMetrics;
import android.widget.ProgressBar;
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
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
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
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Vector;

import dk.bearware.AudioBlock;
import dk.bearware.AudioPreprocessor;
import dk.bearware.AudioPreprocessorType;
import dk.bearware.BannedUser;
import dk.bearware.BitmapFormat;
import dk.bearware.Channel;
import dk.bearware.DesktopProtocol;
import dk.bearware.DesktopWindow;
import dk.bearware.FileTransfer;
import dk.bearware.FileTransferStatus;
import dk.bearware.FourCC;
import dk.bearware.MediaFilePlayback;
import dk.bearware.MediaFilePlaybackConstants;
import dk.bearware.RemoteFile;
import dk.bearware.ServerProperties;
import dk.bearware.VideoCaptureDevice;
import dk.bearware.VideoCodec;
import dk.bearware.VideoFormat;
import dk.bearware.VideoFrame;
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
        ClientEventListener.OnCmdFileNewListener,
        ClientEventListener.OnCmdFileRemoveListener,
        ClientEventListener.OnFileTransferListener,
        ClientEventListener.OnUserStateChangeListener,
        ClientEventListener.OnCmdUserAccountListener,
        ClientEventListener.OnCmdBannedUserListener,
        ClientEventListener.OnCmdSuccessListener,
        ClientEventListener.OnUserVideoCaptureListener {

    private static final int REQ_RECORD_AUDIO = 1002;
    private static final int STATUSMODE_AWAY = 0x01;
    private static final int STATUSMODE_BUSY = 0x02;
    private static final int STATUSMODE_QUESTION = 0x04;
    private static final String PFP_PREFIX = "CTPFP|";
    private static final int PFP_CHUNK = 380;
    private static final String HAND_PREFIX = "CTHAND|";
    private static final int REQ_CAMERA = 1004;
    private static final int REQ_PICK_UPLOAD = 1005;
    private static final int REQ_PICK_STREAM = 1006;
    private static final int REQ_SCREEN_CAPTURE = 1007;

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
    /** True while the user wants the call. Auto-reconnect runs until the login is back. */
    private boolean wantCall = false;
    private boolean connecting = false;
    private int lastChannelId = 0;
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
    private int myChannelId = 0;

    private TextView statusText;
    private LinearLayout chatList;
    private LinearLayout channelList;
    private GridLayout voiceGrid;
    private EditText chatInput;
    private ScrollView chatScroll;
    private ImageButton micButton;
    private ImageButton deafenButton;
    private ImageButton cameraButton;
    private ImageButton screenButton;
    private ImageButton voiceFxButton;
    private ImageButton handButton;
    private VoiceFxMic voiceFxMic;
    private final Object voiceFxLock = new Object();
    private long voiceBlockIndex = 0;
    private TextView handStatus;
    private TextView chatModeChannel;
    private TextView chatModeGlobal;

    // Top icon tab bar and its pages
    private ImageButton tabChannels;
    private ImageButton tabPeople;
    private ImageButton tabChat;
    private ImageButton tabPrivate;
    private ImageButton tabMedia;
    private ImageButton tabFiles;
    private ImageButton tabStreaming;
    private ImageButton tabManagement;
    private HorizontalScrollView tabScroll;
    private LinearLayout tabBar;
    private View pageChannels;
    private View pagePeople;
    private View pageChat;
    private View pagePrivate;
    private View pageMedia;
    private View pageFiles;
    private View pageStreaming;
    private View pageManagement;
    private LinearLayout managementBox;
    private LinearLayout privateListPage;
    private LinearLayout privateChatPage;
    private LinearLayout privateConvList;
    private LinearLayout privateMsgList;
    private TextView privateChatTitle;
    private EditText privateInput;
    private ScrollView privateScroll;
    private LinearLayout mediaList;
    private LinearLayout filesList;
    private EditText filesSearch;
    private TextView filesUpload;
    private LinearLayout streamBox;
    private int currentTab = 0;
    private int privateTargetId = -1;
    private boolean privateChatOpen = false;
    private Runnable scrollTabRunnable;

    // Watching another user's camera
    private AlertDialog videoDialog;
    private ImageView videoImageView;
    private TextView videoStatusView;
    private Bitmap videoBitmap;
    private int videoTargetId = 0;
    private String videoTargetName = "";
    private long videoLastFrameAt = 0;
    private final Runnable videoTick = new Runnable() {
        @Override
        public void run() {
            if (videoDialog == null) {
                return;
            }
            pumpUserVideo();
            handler.postDelayed(this, 66);
        }
    };
    private boolean activityResumed = false;
    private int pendingPrivateOpen = 0;

    // Live camera strip on the People page
    private View liveVideoScroll;
    private LinearLayout liveVideoBox;
    private final List<Integer> liveVideoIds = new ArrayList<>();
    private final Map<Integer, ImageView> liveVideoViews = new HashMap<>();
    private final Map<Integer, Bitmap> liveVideoBitmaps = new HashMap<>();
    private boolean liveVideoRunning = false;
    private final Runnable liveVideoTick = new Runnable() {
        @Override
        public void run() {
            if (!liveVideoRunning) {
                return;
            }
            updateLiveVideos();
            handler.postDelayed(this, 120);
        }
    };

    // Server Management (from TeamTalk Plus)
    private final List<UserAccount> userAccounts = new ArrayList<>();
    private LinearLayout accountsListBox;
    private AlertDialog accountsDialog;
    private int pendingAccountDeleteCmdId = 0;
    private UserAccount pendingAccountAfterDelete = null;
    private final List<BannedUser> bannedUsers = new ArrayList<>();
    private LinearLayout bansListBox;
    private AlertDialog bansDialog;

    // Chat lines (TeamTalk Plus style)
    private static final int LINE_CHANNEL = 0;
    private static final int LINE_BROADCAST = 1;
    private static final int LINE_PRIVATE = 2;
    private static final int LINE_LOG = 3;
    private static final int LINE_ERROR = 4;

    private static class ChatLine {
        int kind;
        boolean mine;
        String sender;
        String text;
        long time;
        int userId;

        ChatLine(int kind, boolean mine, String sender, String text, long time, int userId) {
            this.kind = kind;
            this.mine = mine;
            this.sender = sender == null ? "" : sender;
            this.text = text == null ? "" : text;
            this.time = time;
            this.userId = userId;
        }
    }

    private final List<ChatLine> channelLines = new ArrayList<>();
    private final List<ChatLine> globalLines = new ArrayList<>();
    private final LinkedHashMap<Integer, List<ChatLine>> privateLines = new LinkedHashMap<>();
    private int chatMode = 0;
    private boolean rebuildScheduled = false;

    // Channel browser (TeamTalk Plus style)
    private int browseChannelId = 0;

    // Camera, screen share and raise hand
    private boolean cameraOn = false;
    private boolean handRaised = false;
    private final Set<Integer> raisedHands = new HashSet<>();
    private boolean screenSharing = false;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader screenReader;
    private long lastScreenFrameAt = 0;

    // Files (TeamTalk X style)
    private final Map<Integer, RemoteFile> remoteFiles = new LinkedHashMap<>();
    private final Map<Integer, FileTransfer> fileTransfers = new LinkedHashMap<>();
    private String filesQuery = "";

    // Streaming (TeamTalk X style)
    private String streamPath = null;
    private String streamFileName = "";
    private boolean streamActive = false;
    private boolean streamPaused = false;
    private long streamStartPosMs = 0;
    private long streamBaseWallMs = 0;
    private TextView streamPosText;
    private final Runnable streamTick = new Runnable() {
        @Override
        public void run() {
            if (!streamActive) {
                return;
            }
            if (streamPosText != null) {
                streamPosText.setText(formatStreamPosition(currentStreamPosMs()));
            }
            handler.postDelayed(this, 1000);
        }
    };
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

    /** Retries the server connection until the login is back, so a call survives network drops. */
    private final Runnable reconnectTick = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(this);
            if (!wantCall || ttclient == null || loggedIn || isFinishing() || isDestroyed()) {
                return;
            }
            if (!connecting) {
                connecting = true;
                setStatus("Reconnecting to " + host + "...");
                try {
                    ttclient.disconnect();
                } catch (Exception ignored) {
                }
                if (!ttclient.connect(host, tcpPort, udpPort, 0, 0, encrypted)) {
                    connecting = false;
                    setStatus("Could not start connection");
                }
            }
            handler.postDelayed(this, 4000);
        }
    };

    /** Starts the reconnect loop if the call is wanted but the login is not there. */
    private void ensureReconnect() {
        if (wantCall && ttclient != null && !loggedIn) {
            handler.removeCallbacks(reconnectTick);
            handler.post(reconnectTick);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        // Android can drop the socket while the app is in the background. Log back in at once.
        ensureReconnect();
        if (currentTab == 2) {
            refreshLiveVideosLayout();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityResumed = false;
        stopLiveVideos();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        int uid = intent.getIntExtra("open_private_user", 0);
        if (uid > 0) {
            if (loggedIn) {
                showTab(3);
                openPrivateChat(uid);
            } else {
                pendingPrivateOpen = uid;
            }
        }
    }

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
        chatList = findViewById(R.id.chatList);
        channelList = findViewById(R.id.channelList);
        voiceGrid = findViewById(R.id.voiceGrid);
        liveVideoScroll = findViewById(R.id.liveVideoScroll);
        liveVideoBox = findViewById(R.id.liveVideoBox);
        chatInput = findViewById(R.id.chatInput);
        chatScroll = findViewById(R.id.chatScroll);
        micButton = findViewById(R.id.micButton);
        deafenButton = findViewById(R.id.deafenButton);
        cameraButton = findViewById(R.id.cameraButton);
        screenButton = findViewById(R.id.screenButton);
        voiceFxButton = findViewById(R.id.voiceFxButton);
        handButton = findViewById(R.id.handButton);
        handStatus = findViewById(R.id.handStatus);
        chatModeChannel = findViewById(R.id.chatModeChannel);
        chatModeGlobal = findViewById(R.id.chatModeGlobal);

        tabChannels = findViewById(R.id.tabChannels);
        tabPeople = findViewById(R.id.tabPeople);
        tabChat = findViewById(R.id.tabChat);
        tabPrivate = findViewById(R.id.tabPrivate);
        tabMedia = findViewById(R.id.tabMedia);
        tabFiles = findViewById(R.id.tabFiles);
        tabStreaming = findViewById(R.id.tabStreaming);
        tabManagement = findViewById(R.id.tabManagement);
        tabScroll = findViewById(R.id.tabScroll);
        tabBar = findViewById(R.id.tabBar);
        pageChannels = findViewById(R.id.pageChannels);
        pagePeople = findViewById(R.id.pagePeople);
        pageChat = findViewById(R.id.pageChat);
        pagePrivate = findViewById(R.id.pagePrivate);
        pageMedia = findViewById(R.id.pageMedia);
        pageFiles = findViewById(R.id.pageFiles);
        pageStreaming = findViewById(R.id.pageStreaming);
        pageManagement = findViewById(R.id.pageManagement);
        managementBox = findViewById(R.id.managementBox);
        privateListPage = findViewById(R.id.privateListPage);
        privateChatPage = findViewById(R.id.privateChatPage);
        privateConvList = findViewById(R.id.privateConvList);
        privateMsgList = findViewById(R.id.privateMsgList);
        privateChatTitle = findViewById(R.id.privateChatTitle);
        privateInput = findViewById(R.id.privateInput);
        privateScroll = findViewById(R.id.privateScroll);
        mediaList = findViewById(R.id.mediaList);
        filesList = findViewById(R.id.filesList);
        filesSearch = findViewById(R.id.filesSearch);
        filesUpload = findViewById(R.id.filesUpload);
        streamBox = findViewById(R.id.streamBox);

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
        eventHandler.registerOnCmdFileNew(this, true);
        eventHandler.registerOnCmdFileRemove(this, true);
        eventHandler.registerOnFileTransfer(this, true);
        eventHandler.registerOnUserStateChange(this, true);
        eventHandler.registerOnUserVideoCapture(this, true);
        eventHandler.registerOnCmdUserAccount(this, true);
        eventHandler.registerOnCmdBannedUser(this, true);
        eventHandler.registerOnCmdSuccess(this, true);

        findViewById(R.id.leaveButton).setOnClickListener(v -> finish());
        tabChat.setOnClickListener(v -> showTab(0));
        tabChannels.setOnClickListener(v -> showTab(1));
        tabPeople.setOnClickListener(v -> showTab(2));
        tabPrivate.setOnClickListener(v -> showTab(3));
        tabMedia.setOnClickListener(v -> showTab(4));
        tabFiles.setOnClickListener(v -> showTab(5));
        tabStreaming.setOnClickListener(v -> showTab(6));
        tabManagement.setOnClickListener(v -> showTab(7));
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
        findViewById(R.id.privateNew).setOnClickListener(v -> pickPrivateTarget());
        findViewById(R.id.privateBack).setOnClickListener(v -> closePrivateChat());
        findViewById(R.id.privateSend).setOnClickListener(v -> sendPrivate());
        privateInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendPrivate();
                return true;
            }
            return false;
        });
        chatModeChannel.setOnClickListener(v -> setChatMode(0));
        chatModeGlobal.setOnClickListener(v -> setChatMode(1));
        findViewById(R.id.sendButton).setOnClickListener(v -> sendChat());
        chatInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat();
                return true;
            }
            return false;
        });
        micButton.setOnClickListener(v -> toggleMic());
        deafenButton.setOnClickListener(v -> toggleDeafen());
        cameraButton.setOnClickListener(v -> toggleCamera());
        screenButton.setOnClickListener(v -> toggleScreenShare());
        voiceFxButton.setOnClickListener(v -> showVoiceEffectDialog());
        handButton.setOnClickListener(v -> toggleHand());
        filesUpload.setOnClickListener(v -> pickUploadFile());
        filesSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                filesQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                rebuildFilesPage();
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });

        updateMicButton();
        updateDeafenButton();
        updateCallButtons();
        updateMicButton();
        updateDeafenButton();
        showTab(1);
        rebuildAll();
        pendingPrivateOpen = getIntent() == null ? 0
                : getIntent().getIntExtra("open_private_user", 0);
        tabScroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol)) {
                sizeTabBar();
            }
        });
        tabScroll.post(this::sizeTabBar);
        handler.post(pollEvents);

        wantCall = true;
        setStatus("Connecting to " + host + "...");
        connecting = true;
        boolean ok = ttclient.connect(host, tcpPort, udpPort, 0, 0, encrypted);
        if (!ok) {
            connecting = false;
            setStatus("Could not start connection");
            ensureReconnect();
        }
    }

    @Override
    protected void onDestroy() {
        wantCall = false;
        connecting = false;
        handler.removeCallbacks(pollEvents);
        handler.removeCallbacks(reconnectTick);
        handler.removeCallbacks(streamTick);
        accountsDialog = null;
        bansDialog = null;
        if (videoDialog != null) {
            try {
                videoDialog.dismiss();
            } catch (Throwable ignored) {
            }
        }
        stopWatchingUserVideo();
        stopLiveVideos();
        liveVideoIds.clear();
        liveVideoViews.clear();
        liveVideoBitmaps.clear();
        if (ttclient != null) {
            try {
                stopCamera();
                stopScreenShare();
                stopMediaStream(true);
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
        if (loggedIn || voiceOn || wantCall) {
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

    // ---- Top icon tabs and pages ----

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (tabScroll != null) {
            tabScroll.post(this::sizeTabBar);
        }
    }

    /** Makes exactly five icons fit on the screen at a time. */
    private void sizeTabBar() {
        if (tabScroll == null || tabBar == null) {
            return;
        }
        int viewW = tabScroll.getWidth();
        if (viewW <= 0) {
            return;
        }
        int w = Math.max(dp(60), viewW / 5);
        boolean changed = false;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            View child = tabBar.getChildAt(i);
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (lp != null && lp.width != w) {
                lp.width = w;
                child.setLayoutParams(lp);
                changed = true;
            }
        }
        if (changed) {
            tabBar.post(() -> scrollTabIntoView(currentTab));
        }
    }

    private View tabForIndex(int index) {
        switch (index) {
            case 0: return tabChat;
            case 1: return tabChannels;
            case 2: return tabPeople;
            case 3: return tabPrivate;
            case 4: return tabMedia;
            case 5: return tabFiles;
            case 6: return tabStreaming;
            case 7: return tabManagement;
            default: return null;
        }
    }

    private View pageForIndex(int index) {
        switch (index) {
            case 0: return pageChat;
            case 1: return pageChannels;
            case 2: return pagePeople;
            case 3: return pagePrivate;
            case 4: return pageMedia;
            case 5: return pageFiles;
            case 6: return pageStreaming;
            case 7: return pageManagement;
            default: return null;
        }
    }

    /** Scrolls the icon bar quickly so the selected icon is in view. */
    private void scrollTabIntoView(int index) {
        if (tabScroll == null || tabBar == null) {
            return;
        }
        final View tab = tabForIndex(index);
        if (tab == null) {
            return;
        }
        if (scrollTabRunnable != null) {
            tabScroll.removeCallbacks(scrollTabRunnable);
        }
        scrollTabRunnable = new Runnable() {
            int tries = 0;

            @Override
            public void run() {
                if (tabScroll == null || tabBar == null || !tabScroll.isAttachedToWindow()) {
                    return;
                }
                int viewW = tabScroll.getWidth();
                int barW = tabBar.getWidth();
                int tabW = tab.getWidth();
                if ((viewW <= 0 || barW <= 0 || tabW <= 0) && tries++ < 20) {
                    tabScroll.postDelayed(this, 50);
                    return;
                }
                if (viewW <= 0 || barW <= 0 || tabW <= 0) {
                    return;
                }
                int max = Math.max(0, barW - viewW);
                int target = tab.getLeft() - (viewW - tabW) / 2;
                if (target < 0) {
                    target = 0;
                }
                if (target > max) {
                    target = max;
                }
                tabScroll.smoothScrollTo(target, 0);
            }
        };
        tabScroll.post(scrollTabRunnable);
    }

    /** Scrolls every list inside a page back to the top. */
    private void scrollPageToTop(View page) {
        if (page == null) {
            return;
        }
        if (page instanceof ScrollView) {
            ((ScrollView) page).scrollTo(0, 0);
            return;
        }
        if (page instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) page;
            for (int i = 0; i < group.getChildCount(); i++) {
                scrollPageToTop(group.getChildAt(i));
            }
        }
    }

    private void showTab(int index) {
        int previousTab = currentTab;
        currentTab = index;
        pageChat.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageChannels.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pagePeople.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        pagePrivate.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        pageMedia.setVisibility(index == 4 ? View.VISIBLE : View.GONE);
        pageFiles.setVisibility(index == 5 ? View.VISIBLE : View.GONE);
        pageStreaming.setVisibility(index == 6 ? View.VISIBLE : View.GONE);
        pageManagement.setVisibility(index == 7 ? View.VISIBLE : View.GONE);
        if (index != 0 && index != 3) {
            scrollPageToTop(pageForIndex(index));
        }
        if (index != 2) {
            stopLiveVideos();
        }
        if (previousTab != index) {
            View page = pageForIndex(index);
            if (page != null) {
                page.setTranslationX((index > previousTab ? 1f : -1f) * dp(56));
                page.animate().translationX(0f).setDuration(160).start();
            }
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
        tabManagement.setColorFilter(currentTab == 7 ? accent : dim);
        tabChat.setSelected(index == 0);
        tabChannels.setSelected(index == 1);
        tabPeople.setSelected(index == 2);
        tabPrivate.setSelected(index == 3);
        tabMedia.setSelected(index == 4);
        tabFiles.setSelected(index == 5);
        tabStreaming.setSelected(index == 6);
        tabManagement.setSelected(index == 7);
        scrollTabIntoView(index);
        if (index == 0) {
            updateChatModeButtons();
            refreshChatList();
        } else if (index == 1) {
            rebuildChannelList();
        } else if (index == 2) {
            rebuildVoiceGrid();
            refreshLiveVideosLayout();
        } else if (index == 3) {
            if (privateChatOpen && privateTargetId > 0) {
                openPrivateChat(privateTargetId);
            } else {
                showPrivateListPage();
            }
        } else if (index == 4) {
            rebuildMediaPage();
        } else if (index == 5) {
            refreshRemoteFiles();
            rebuildFilesPage();
        } else if (index == 6) {
            rebuildStreamPage();
        } else if (index == 7) {
            rebuildManagementPage();
        }
    }

    private void setChatMode(int mode) {
        chatMode = mode;
        updateChatModeButtons();
        refreshChatList();
    }

    private void updateChatModeButtons() {
        if (chatModeChannel == null || chatModeGlobal == null) {
            return;
        }
        chatModeChannel.setBackgroundResource(chatMode == 0
                ? R.drawable.bg_wa_chip_selected : R.drawable.bg_wa_chip);
        chatModeGlobal.setBackgroundResource(chatMode == 1
                ? R.drawable.bg_wa_chip_selected : R.drawable.bg_wa_chip);
        chatModeChannel.setTextColor(chatMode == 0 ? 0xFF00D4AA : 0xFF9E9E9E);
        chatModeGlobal.setTextColor(chatMode == 1 ? 0xFF00D4AA : 0xFF9E9E9E);
        chatModeChannel.setSelected(chatMode == 0);
        chatModeGlobal.setSelected(chatMode == 1);
    }

    /** Chat log line from the app, shown like TeamTalk Plus history lines. */
    private void appendChat(String line) {
        addChannelLine(new ChatLine(LINE_LOG, false, "", line, System.currentTimeMillis(), 0));
    }

    private void addChannelLine(ChatLine line) {
        channelLines.add(line);
        if (channelLines.size() > 400) {
            channelLines.remove(0);
        }
        if (currentTab == 0 && chatMode == 0) {
            refreshChatList();
        }
    }

    private void addGlobalLine(ChatLine line) {
        globalLines.add(line);
        if (globalLines.size() > 400) {
            globalLines.remove(0);
        }
        if (currentTab == 0 && chatMode == 1) {
            refreshChatList();
        }
    }

    private void addPrivateLine(int userId, ChatLine line) {
        List<ChatLine> list = privateLinesFor(userId);
        list.add(line);
        if (list.size() > 400) {
            list.remove(0);
        }
        if (currentTab == 3) {
            if (privateChatOpen && privateTargetId == userId) {
                refreshPrivateChat();
            } else if (!privateChatOpen) {
                refreshPrivateConversationList();
            }
        }
    }

    private List<ChatLine> privateLinesFor(int userId) {
        List<ChatLine> list = privateLines.get(userId);
        if (list == null) {
            list = new ArrayList<>();
            privateLines.put(userId, list);
        }
        return list;
    }

    /** True if the last line is the same message we just added after sending it. */
    private boolean isRecentOwnPrivateLine(int uid, String text, long now) {
        List<ChatLine> list = privateLines.get(uid);
        if (list == null || list.isEmpty() || text == null) {
            return false;
        }
        ChatLine last = list.get(list.size() - 1);
        return last.kind == LINE_PRIVATE && last.mine && text.equals(last.text)
                && Math.abs(now - last.time) < 10000;
    }

    private void appendPrivate(String line) {
        if (privateTargetId > 0) {
            addPrivateLine(privateTargetId,
                    new ChatLine(LINE_LOG, false, "", line, System.currentTimeMillis(), 0));
        } else {
            appendChat(line);
        }
    }

    private void scrollToBottom(ScrollView scroll) {
        if (scroll == null) {
            return;
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    /** Hides the on-screen keyboard after a message is sent. */
    private void hideKeyboard() {
        try {
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null) {
                if (focus != null) {
                    imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
                } else if (chatInput != null) {
                    imm.hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
                }
            }
            if (focus != null) {
                focus.clearFocus();
            }
        } catch (Throwable ignored) {
        }
    }

    private void refreshChatList() {
        if (chatList == null) {
            return;
        }
        chatList.removeAllViews();
        List<ChatLine> lines = chatMode == 0 ? channelLines : globalLines;
        if (lines.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(chatMode == 0
                    ? "No messages in this channel yet."
                    : "No global messages yet.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setPadding(dp(12), dp(16), dp(12), dp(16));
            chatList.addView(empty);
        } else {
            for (ChatLine l : lines) {
                chatList.addView(makeMessageRow(l));
            }
        }
        scrollToBottom(chatScroll);
    }

    private static String formatLineTime(long t) {
        try {
            return new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(t));
        } catch (Throwable e) {
            return "";
        }
    }

    /** One chat row in the TeamTalk Plus style: bold message text, sender and time below it. */
    private View makeMessageRow(final ChatLine l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(8);
        box.setPadding(p, dp(6), p, dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(2), dp(4), dp(2));
        box.setLayoutParams(lp);

        if (l.kind == LINE_LOG || l.kind == LINE_ERROR) {
            box.setBackgroundColor(l.kind == LINE_ERROR ? 0xFF5A1E1E : 0xFF202020);
            TextView msg = new TextView(this);
            msg.setText(l.text);
            msg.setTextColor(l.kind == LINE_ERROR ? 0xFFFFD5D5 : 0xFFB0B0B0);
            msg.setTextSize(12);
            box.addView(msg);
            TextView time = new TextView(this);
            time.setText(formatLineTime(l.time));
            time.setTextColor(0xFF888888);
            time.setTextSize(10);
            time.setGravity(Gravity.END);
            box.addView(time);
        } else {
            box.setBackgroundColor(l.mine ? 0xFF659F5D : 0xFF4C9FFF);
            TextView msg = new TextView(this);
            msg.setText(l.text);
            msg.setAutoLinkMask(android.text.util.Linkify.WEB_URLS
                    | android.text.util.Linkify.EMAIL_ADDRESSES);
            msg.setTextColor(0xFFFFFFFF);
            msg.setTextSize(14);
            msg.setTypeface(null, Typeface.BOLD);
            box.addView(msg);
            LinearLayout bottom = new LinearLayout(this);
            bottom.setOrientation(LinearLayout.HORIZONTAL);
            bottom.setGravity(Gravity.END);
            TextView name = new TextView(this);
            name.setText(l.sender);
            name.setTextColor(0xFFFFFFFF);
            name.setTextSize(11);
            bottom.addView(name);
            TextView time = new TextView(this);
            time.setText("  " + formatLineTime(l.time));
            time.setTextColor(0xFFFFFFFF);
            time.setTextSize(11);
            bottom.addView(time);
            box.addView(bottom);
        }
        box.setOnLongClickListener(v -> {
            showMessageActions(l);
            return true;
        });
        return box;
    }

    private void showMessageActions(final ChatLine l) {
        final List<String> items = new ArrayList<>();
        items.add("Copy Message");
        if (l.kind != LINE_LOG && l.kind != LINE_ERROR && !TextUtils.isEmpty(l.sender)) {
            items.add("Copy Name");
        }
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(l.kind == LINE_LOG || l.kind == LINE_ERROR ? "Message" : l.sender)
                .setItems(arr, (d, which) -> {
                    String text = which == 0 ? l.text : l.sender;
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("ColliderTalk", text));
                            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Throwable ignored) {
                    }
                })
                .show();
    }

    private String userNameForId(int userId) {
        User u = users.get(userId);
        if (u != null) {
            return displayName(u);
        }
        if (ttclient != null && ttclient.getMyUserID() == userId) {
            return "You";
        }
        return "User #" + userId;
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
            Toast.makeText(this, "No other users online", Toast.LENGTH_SHORT).show();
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
                    int uid = targets.get(which).nUserID;
                    d.dismiss();
                    showTab(3);
                    openPrivateChat(uid);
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
            appendPrivate("[private] Pick an online user first");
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
            addPrivateLine(privateTargetId, new ChatLine(LINE_PRIVATE, true, "You", text,
                    System.currentTimeMillis(), ttclient.getMyUserID()));
            privateInput.setText("");
            hideKeyboard();
            playSound("message_self", "message_self");
        }
    }

    /** Opens the private chat page for one user, like TeamTalk Plus TextMessageActivity. */
    private void openPrivateChat(int userId) {
        privateTargetId = userId;
        privateChatOpen = true;
        cancelDirectMessageNotification(userId);
        if (privateListPage != null) {
            privateListPage.setVisibility(View.GONE);
        }
        if (privateChatPage != null) {
            privateChatPage.setVisibility(View.VISIBLE);
        }
        if (privateChatTitle != null) {
            privateChatTitle.setText(userNameForId(userId));
        }
        refreshPrivateChat();
    }

    private void closePrivateChat() {
        showPrivateListPage();
    }

    private void showPrivateListPage() {
        privateChatOpen = false;
        if (privateChatPage != null) {
            privateChatPage.setVisibility(View.GONE);
        }
        if (privateListPage != null) {
            privateListPage.setVisibility(View.VISIBLE);
        }
        refreshPrivateConversationList();
    }

    private void refreshPrivateChat() {
        if (privateMsgList == null) {
            return;
        }
        if (privateChatTitle != null) {
            privateChatTitle.setText(userNameForId(privateTargetId));
        }
        privateMsgList.removeAllViews();
        List<ChatLine> lines = privateLines.get(privateTargetId);
        if (lines == null || lines.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No messages yet.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setPadding(dp(12), dp(16), dp(12), dp(16));
            privateMsgList.addView(empty);
        } else {
            for (ChatLine l : lines) {
                privateMsgList.addView(makeMessageRow(l));
            }
        }
        scrollToBottom(privateScroll);
    }

    private void refreshPrivateConversationList() {
        if (privateConvList == null) {
            return;
        }
        privateConvList.removeAllViews();
        List<Integer> ids = new ArrayList<>();
        for (Map.Entry<Integer, List<ChatLine>> e : privateLines.entrySet()) {
            if (!e.getValue().isEmpty()) {
                ids.add(e.getKey());
            }
        }
        Collections.sort(ids, (a, b) -> {
            List<ChatLine> la = privateLines.get(a);
            List<ChatLine> lb = privateLines.get(b);
            long ta = la == null || la.isEmpty() ? 0 : la.get(la.size() - 1).time;
            long tb = lb == null || lb.isEmpty() ? 0 : lb.get(lb.size() - 1).time;
            return Long.compare(tb, ta);
        });
        if (ids.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No private conversations yet.\nTap New Message to start one.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24), dp(40), dp(24), dp(40));
            privateConvList.addView(empty);
            return;
        }
        for (final int uid : ids) {
            List<ChatLine> lines = privateLines.get(uid);
            ChatLine last = lines.get(lines.size() - 1);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(60));
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackgroundResource(R.drawable.bg_list_item);

            String raw = userNameForId(uid);
            Bitmap bmp = memberAvatar(users.get(uid), raw, false);
            int sz = dp(40);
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
                g.setColor(MEMBER_AVATAR_COLORS[Math.abs(sum) % MEMBER_AVATAR_COLORS.length]);
                av.setBackground(g);
                av.setGravity(Gravity.CENTER);
                av.setText(raw.isEmpty() ? "?" : raw.substring(0, 1).toUpperCase(Locale.ROOT));
                av.setTextColor(0xFFFFFFFF);
                av.setTextSize(16);
                av.setTypeface(null, Typeface.BOLD);
                row.addView(av);
            }
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = dp(10);
            mid.setLayoutParams(mlp);
            TextView name = new TextView(this);
            name.setText(raw + (users.containsKey(uid) ? "" : " (offline)"));
            name.setTextColor(0xFFE0E0E0);
            name.setTextSize(15);
            name.setTypeface(null, Typeface.BOLD);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(name);
            TextView preview = new TextView(this);
            String pv = last.text == null ? "" : last.text.replace("\n", " ");
            if (last.kind == LINE_PRIVATE && !last.mine) {
                pv = last.sender + ": " + pv;
            } else if (last.kind == LINE_PRIVATE && last.mine) {
                pv = "You: " + pv;
            }
            preview.setText(pv);
            preview.setTextColor(0xFF888888);
            preview.setTextSize(12);
            preview.setSingleLine(true);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(preview);
            row.addView(mid);
            TextView time = new TextView(this);
            time.setText(formatLineTime(last.time));
            time.setTextColor(0xFF777777);
            time.setTextSize(11);
            row.addView(time);

            row.setOnClickListener(v -> openPrivateChat(uid));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle(raw)
                        .setItems(new String[]{"Open Chat", "Clear Chat"}, (d, which) -> {
                            if (which == 0) {
                                openPrivateChat(uid);
                            } else {
                                privateLines.remove(uid);
                                refreshPrivateConversationList();
                            }
                        })
                        .show();
                return true;
            });
            privateConvList.addView(row);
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
        TextMessage msg = new TextMessage();
        if (chatMode == 1) {
            msg.nMsgType = TextMsgType.MSGTYPE_BROADCAST;
            msg.szMessage = text;
        } else {
            if (myChannelId == 0) {
                appendChat("[chat] Join a channel first");
                return;
            }
            msg.nMsgType = TextMsgType.MSGTYPE_CHANNEL;
            msg.nChannelID = myChannelId;
            msg.szMessage = text;
        }
        int cmdid = ttclient.doTextMessage(msg);
        if (cmdid <= 0) {
            appendChat("[chat] Send failed");
        } else {
            chatInput.setText("");
            hideKeyboard();
            playSound("message_self", "message_self");
        }
    }

    // ---- Server Management tab (from TeamTalk Plus) ----

    private void rebuildManagementPage() {
        if (managementBox == null) {
            return;
        }
        managementBox.removeAllViews();
        TextView title = new TextView(this);
        title.setText("Server Management");
        title.setTextColor(0xFF00D4AA);
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(10));
        managementBox.addView(title);

        if (!loggedIn) {
            addManageHint("Connect to a server first.");
            return;
        }
        boolean admin = (myUserType & UserType.USERTYPE_ADMIN) != 0;
        boolean canEditProps = (myUserRights & UserRight.USERRIGHT_UPDATE_SERVERPROPERTIES) != 0;
        boolean canBan = (myUserRights & UserRight.USERRIGHT_BAN_USERS) != 0;

        addManageButton("Server Information",
                canEditProps ? "View and change the server name and message of the day"
                        : "View the server name and message of the day",
                this::showServerProperties);
        if (admin) {
            addManageButton("User Accounts",
                    "Create, change or delete server user accounts",
                    this::showUserAccounts);
        } else {
            addManageHint("User accounts are available to server admins only.");
        }
        if (canBan) {
            addManageButton("Server Banned Users",
                    "View and remove server bans",
                    this::showBannedUsers);
        } else {
            addManageHint("Banned users are available to users with the ban right only.");
        }
    }

    private void addManageHint(String text) {
        TextView hint = new TextView(this);
        hint.setText(text);
        hint.setTextColor(0xFF888888);
        hint.setTextSize(12);
        hint.setPadding(dp(4), dp(8), dp(4), dp(8));
        managementBox.addView(hint);
    }

    private void addManageButton(String label, String sub, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.bg_card);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(label + ". " + sub);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(0xFFE0E0E0);
        l.setTextSize(15);
        l.setTypeface(null, Typeface.BOLD);
        l.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(l);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextColor(0xFF888888);
        s.setTextSize(12);
        s.setPadding(0, dp(2), 0, 0);
        s.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(s);
        row.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        managementBox.addView(row, lp);
    }

    private EditText manageInput(LinearLayout box, String hint, String value, boolean enabled) {
        TextView label = new TextView(this);
        label.setText(hint);
        label.setTextColor(0xFF888888);
        label.setTextSize(12);
        label.setPadding(0, dp(8), 0, 0);
        box.addView(label);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setContentDescription(hint);
        e.setText(value == null ? "" : value);
        e.setTextColor(0xFFE0E0E0);
        e.setHintTextColor(0xFF888888);
        e.setTextSize(13);
        e.setBackgroundResource(R.drawable.bg_input);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setSingleLine(true);
        e.setEnabled(enabled);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private static int parseIntOrZero(String s) {
        try {
            return Integer.parseInt(s == null ? "" : s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private void showServerProperties() {
        if (ttclient == null || !loggedIn) {
            Toast.makeText(this, "Connect to a server first.", Toast.LENGTH_SHORT).show();
            return;
        }
        ServerProperties props = new ServerProperties();
        if (!ttclient.getServerProperties(props)) {
            Toast.makeText(this, "Server information is not available.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean canEdit =
                (myUserRights & UserRight.USERRIGHT_UPDATE_SERVERPROPERTIES) != 0;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));

        final EditText nameEd = manageInput(box, "Server name",
                nullToEmpty(props.szServerName), canEdit);
        final EditText motdEd = manageInput(box, "Message of the day",
                nullToEmpty(props.szMOTD), canEdit);
        motdEd.setSingleLine(false);
        motdEd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        final EditText maxEd = manageInput(box, "Max users (0 = no limit)",
                String.valueOf(Math.max(0, props.nMaxUsers)), canEdit);
        maxEd.setInputType(InputType.TYPE_CLASS_NUMBER);

        ScrollView propsScroll = new ScrollView(this);
        propsScroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Server Information")
                .setView(propsScroll)
                .setNegativeButton(canEdit ? "Cancel" : "Close", null);
        if (canEdit) {
            b.setPositiveButton("Save", (d, w) -> {
                if (ttclient == null || !loggedIn) {
                    return;
                }
                ServerProperties update = new ServerProperties();
                if (!ttclient.getServerProperties(update)) {
                    return;
                }
                update.szServerName = nameEd.getText().toString().trim();
                update.szMOTD = motdEd.getText().toString();
                update.nMaxUsers = Math.max(0, parseIntOrZero(maxEd.getText().toString()));
                int id = ttclient.doUpdateServer(update);
                if (id > 0) {
                    appendChat("[management] Server information saved");
                    Toast.makeText(this, "Server information saved", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Could not save server information",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
        b.show();
    }

    // ---- User accounts ----

    private void showUserAccounts() {
        if (ttclient == null || !loggedIn) {
            Toast.makeText(this, "Connect to a server first.", Toast.LENGTH_SHORT).show();
            return;
        }
        if ((myUserType & UserType.USERTYPE_ADMIN) == 0) {
            Toast.makeText(this, "Only server admins can manage user accounts.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        userAccounts.clear();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), dp(8));
        accountsListBox = box;
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        accountsDialog = new AlertDialog.Builder(this)
                .setTitle("User Accounts")
                .setView(sv)
                .setNegativeButton("Close", null)
                .setNeutralButton("Add Account", null)
                .create();
        accountsDialog.setOnDismissListener(d -> {
            accountsDialog = null;
            accountsListBox = null;
        });
        accountsDialog.setOnShowListener(d -> {
            if (accountsDialog != null) {
                accountsDialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                        .setOnClickListener(v -> {
                            UserAccount acc = new UserAccount();
                            acc.uUserType = UserType.USERTYPE_DEFAULT;
                            acc.uUserRights = defaultAccountRights();
                            showUserAccountEdit(acc, true);
                        });
            }
        });
        accountsDialog.show();
        refreshAccountsDialog();
        int id = ttclient.doListUserAccounts(0, 1000000);
        if (id <= 0) {
            Toast.makeText(this, "Could not load user accounts", Toast.LENGTH_SHORT).show();
        }
    }

    private static int defaultAccountRights() {
        return UserRight.USERRIGHT_MULTI_LOGIN
                | UserRight.USERRIGHT_VIEW_ALL_USERS
                | UserRight.USERRIGHT_CREATE_TEMPORARY_CHANNEL
                | UserRight.USERRIGHT_TEXTMESSAGE_CHANNEL
                | UserRight.USERRIGHT_TEXTMESSAGE_USER
                | UserRight.USERRIGHT_UPLOAD_FILES
                | UserRight.USERRIGHT_DOWNLOAD_FILES
                | UserRight.USERRIGHT_TRANSMIT_VOICE
                | UserRight.USERRIGHT_TRANSMIT_VIDEOCAPTURE
                | UserRight.USERRIGHT_TRANSMIT_DESKTOP
                | UserRight.USERRIGHT_TRANSMIT_MEDIAFILE_AUDIO
                | UserRight.USERRIGHT_TRANSMIT_MEDIAFILE_VIDEO;
    }

    private void refreshAccountsDialog() {
        if (accountsListBox == null || accountsDialog == null || !accountsDialog.isShowing()) {
            return;
        }
        accountsListBox.removeAllViews();
        if (userAccounts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No user accounts listed yet.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setPadding(dp(8), dp(16), dp(8), dp(16));
            accountsListBox.addView(empty);
            return;
        }
        List<UserAccount> sorted = new ArrayList<>(userAccounts);
        Collections.sort(sorted, (a, b) -> {
            String n1 = nullToEmpty(a.szUsername);
            String n2 = nullToEmpty(b.szUsername);
            return n1.compareToIgnoreCase(n2);
        });
        for (final UserAccount acc : sorted) {
            boolean admin = (acc.uUserType & UserType.USERTYPE_ADMIN) != 0;
            String username = nullToEmpty(acc.szUsername);
            String type = admin ? "Administrator" : "Default user";
            String note = nullToEmpty(acc.szNote);
            String desc = username + ", " + type + (note.isEmpty() ? "" : ", " + note);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundResource(R.drawable.bg_list_item);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setMinimumHeight(dp(48));
            row.setClickable(true);
            row.setFocusable(true);
            row.setContentDescription(desc);
            TextView n = new TextView(this);
            n.setText(username);
            n.setTextColor(0xFFE0E0E0);
            n.setTextSize(14);
            n.setTypeface(null, Typeface.BOLD);
            n.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(n);
            TextView s = new TextView(this);
            s.setText(type + (note.isEmpty() ? "" : "  \u2014  " + note));
            s.setTextColor(0xFF888888);
            s.setTextSize(12);
            s.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(s);
            row.setOnClickListener(v -> showAccountOptions(acc));
            accountsListBox.addView(row);
        }
    }

    private void showAccountOptions(final UserAccount acc) {
        String username = nullToEmpty(acc.szUsername);
        new AlertDialog.Builder(this)
                .setTitle(username)
                .setItems(new String[]{"Edit Account", "Delete Account"}, (d, which) -> {
                    if (which == 0) {
                        showUserAccountEdit(acc, false);
                    } else {
                        confirmDeleteAccount(acc);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteAccount(final UserAccount acc) {
        final String username = nullToEmpty(acc.szUsername);
        new AlertDialog.Builder(this)
                .setTitle("Delete Account")
                .setMessage("Delete the user account \"" + username + "\"?")
                .setPositiveButton("Delete", (d, w) -> {
                    int id = ttclient == null ? 0 : ttclient.doDeleteUserAccount(username);
                    if (id > 0) {
                        userAccounts.remove(acc);
                        refreshAccountsDialog();
                        appendChat("[management] Deleted user account " + username);
                        Toast.makeText(this, "User account deleted", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Could not delete the user account",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showUserAccountEdit(final UserAccount existing, final boolean isNew) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        final EditText userEd = manageInput(box, "Username",
                isNew ? "" : nullToEmpty(existing.szUsername), isNew);
        final EditText passEd = manageInput(box, "Password",
                nullToEmpty(existing.szPassword), true);
        passEd.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passEd.setSingleLine(true);
        final EditText noteEd = manageInput(box, "Note (optional)",
                nullToEmpty(existing.szNote), true);
        final EditText chanEd = manageInput(box, "Initial channel (optional)",
                nullToEmpty(existing.szInitChannel), true);
        final int[] type = {(existing.uUserType & UserType.USERTYPE_ADMIN) != 0
                ? UserType.USERTYPE_ADMIN : UserType.USERTYPE_DEFAULT};
        final TextView typeRow = new TextView(this);
        typeRow.setText("Account type: "
                + (type[0] == UserType.USERTYPE_ADMIN ? "Administrator" : "Default user"));
        typeRow.setTextColor(0xFF00D4AA);
        typeRow.setTextSize(13);
        typeRow.setBackgroundResource(R.drawable.bg_input);
        typeRow.setPadding(dp(12), dp(10), dp(12), dp(10));
        typeRow.setClickable(true);
        typeRow.setFocusable(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        box.addView(typeRow, tlp);
        typeRow.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Account type")
                .setSingleChoiceItems(new String[]{"Default user", "Administrator"},
                        type[0] == UserType.USERTYPE_ADMIN ? 1 : 0, (d, which) -> {
                            type[0] = which == 1
                                    ? UserType.USERTYPE_ADMIN : UserType.USERTYPE_DEFAULT;
                            typeRow.setText("Account type: " + (which == 1
                                    ? "Administrator" : "Default user"));
                            d.dismiss();
                        })
                .show());
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(isNew ? "Add User Account" : "Edit User Account")
                .setView(sv)
                .setPositiveButton("Save", (d, w) -> saveUserAccount(existing, isNew,
                        userEd, passEd, noteEd, chanEd, type[0]))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveUserAccount(UserAccount existing, boolean isNew, EditText userEd,
                                 EditText passEd, EditText noteEd, EditText chanEd, int userType) {
        if (ttclient == null || !loggedIn) {
            return;
        }
        String username = userEd.getText().toString().trim();
        if (username.isEmpty()) {
            Toast.makeText(this, "The username is required.", Toast.LENGTH_SHORT).show();
            return;
        }
        UserAccount acc = new UserAccount();
        if (!isNew) {
            acc.copy(existing);
        } else {
            acc.uUserRights = defaultAccountRights();
        }
        acc.szUsername = username;
        acc.szPassword = passEd.getText().toString();
        acc.uUserType = userType;
        acc.szNote = noteEd.getText().toString().trim();
        acc.szInitChannel = chanEd.getText().toString().trim();
        if (isNew) {
            int id = ttclient.doNewUserAccount(acc);
            if (id > 0) {
                userAccounts.add(acc);
                refreshAccountsDialog();
                appendChat("[management] Created user account " + username);
                Toast.makeText(this, "User account created", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Could not create the user account",
                        Toast.LENGTH_SHORT).show();
            }
        } else {
            // The Java SDK has no update call, so replace the account.
            int id = ttclient.doDeleteUserAccount(nullToEmpty(existing.szUsername));
            if (id > 0) {
                pendingAccountDeleteCmdId = id;
                pendingAccountAfterDelete = acc;
                Toast.makeText(this, "Saving account...", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Could not update the user account",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ---- Server bans ----

    private void showBannedUsers() {
        if (ttclient == null || !loggedIn) {
            Toast.makeText(this, "Connect to a server first.", Toast.LENGTH_SHORT).show();
            return;
        }
        bannedUsers.clear();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), dp(8));
        bansListBox = box;
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        bansDialog = new AlertDialog.Builder(this)
                .setTitle("Server Banned Users")
                .setView(sv)
                .setNegativeButton("Close", null)
                .create();
        bansDialog.setOnDismissListener(d -> {
            bansDialog = null;
            bansListBox = null;
        });
        bansDialog.show();
        refreshBansDialog();
        int id = ttclient.doListBans(0, 0, 1000000);
        if (id <= 0) {
            Toast.makeText(this, "Could not load banned users", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshBansDialog() {
        if (bansListBox == null || bansDialog == null || !bansDialog.isShowing()) {
            return;
        }
        bansListBox.removeAllViews();
        if (bannedUsers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No banned users.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setPadding(dp(8), dp(16), dp(8), dp(16));
            bansListBox.addView(empty);
            return;
        }
        for (final BannedUser b : new ArrayList<>(bannedUsers)) {
            String nick = nullToEmpty(b.szNickname);
            String user = nullToEmpty(b.szUsername);
            String ip = nullToEmpty(b.szIPAddress);
            String channel = nullToEmpty(b.szChannelPath);
            String owner = nullToEmpty(b.szOwner);
            String time = nullToEmpty(b.szBanTime);
            StringBuilder sb = new StringBuilder();
            if (!nick.isEmpty()) {
                sb.append(nick);
                if (!user.isEmpty()) {
                    sb.append(" (").append(user).append(")");
                }
            } else if (!user.isEmpty()) {
                sb.append(user);
            } else {
                sb.append("Banned user");
            }
            if (!ip.isEmpty()) {
                sb.append(", IP ").append(ip);
            }
            if (!channel.isEmpty()) {
                sb.append(", channel ").append(channel);
            }
            if (!owner.isEmpty()) {
                sb.append(", by ").append(owner);
            }
            if (!time.isEmpty()) {
                sb.append(", ").append(time);
            }
            String desc = sb.toString();
            TextView row = new TextView(this);
            row.setText(desc);
            row.setTextColor(0xFFE0E0E0);
            row.setTextSize(13);
            row.setBackgroundResource(R.drawable.bg_list_item);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setMinimumHeight(dp(48));
            row.setClickable(true);
            row.setFocusable(true);
            row.setContentDescription(desc);
            row.setOnClickListener(v -> confirmUnban(b));
            bansListBox.addView(row);
        }
    }

    private void confirmUnban(final BannedUser b) {
        String who = !nullToEmpty(b.szNickname).isEmpty() ? b.szNickname
                : (!nullToEmpty(b.szIPAddress).isEmpty() ? b.szIPAddress
                        : nullToEmpty(b.szUsername));
        new AlertDialog.Builder(this)
                .setTitle("Remove ban")
                .setMessage("Remove the ban for " + who + "?")
                .setPositiveButton("Remove Ban", (d, w) -> {
                    int id = ttclient == null ? 0 : ttclient.doUnBanUserEx(b);
                    if (id > 0) {
                        bannedUsers.remove(b);
                        refreshBansDialog();
                        appendChat("[management] Removed ban for " + who);
                        Toast.makeText(this, "Ban removed", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Could not remove the ban",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static boolean sameBan(BannedUser a, BannedUser b) {
        if (a == null || b == null) {
            return false;
        }
        return nullToEmpty(a.szIPAddress).equalsIgnoreCase(nullToEmpty(b.szIPAddress))
                && nullToEmpty(a.szUsername).equalsIgnoreCase(nullToEmpty(b.szUsername))
                && nullToEmpty(a.szChannelPath).equalsIgnoreCase(nullToEmpty(b.szChannelPath))
                && nullToEmpty(a.szNickname).equalsIgnoreCase(nullToEmpty(b.szNickname));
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
        if (ttclient == null) {
            return;
        }
        if (!loggedIn) {
            appendChat("[voice] Connect and join a server first");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        initAudioDevices();
        if (deafened) {
            deafened = false;
            updateDeafenButton();
        }
        ttclient.setSoundOutputMute(false);
        applyAudioProcessing();
        String fx = settings.voiceEffect == null ? VoiceFx.NORMAL : settings.voiceEffect;
        if (!VoiceFx.isNormal(fx)) {
            if (startVoiceEffects(fx)) {
                return;
            }
            appendChat("[voice] Voice effect could not start. Using normal voice.");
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

    /**
     * Voice effects path: the app captures the microphone itself, runs the effect and
     * hands PCM blocks to the SDK with insertAudioBlock(). The SDK microphone is off.
     */
    private boolean startVoiceEffects(String fx) {
        try {
            ttclient.enableVoiceTransmission(false);
            ttclient.closeSoundInputDevice();
            ttclient.enableVoiceActivation(false);
        } catch (Throwable ignored) {
        }
        voiceBlockIndex = 0;
        final VoiceFxMic mic = new VoiceFxMic();
        boolean ok = mic.start(fx, settings, (data, samples, sampleRate) ->
                sendVoiceBlock(data, samples, sampleRate));
        if (!ok) {
            return false;
        }
        voiceFxMic = mic;
        voiceOn = true;
        CallService.setMicOn(this, true);
        updateMicButton();
        rebuildVoiceGrid();
        appendChat("[voice] Voice effect: " + VoiceFx.labelOf(fx));
        return true;
    }

    private void sendVoiceBlock(short[] data, int samples, int sampleRate) {
        synchronized (voiceFxLock) {
            if (!voiceOn || ttclient == null || voiceFxMic == null) {
                return;
            }
            try {
                byte[] pcm = new byte[samples * 2];
                for (int i = 0; i < samples; i++) {
                    short v = data[i];
                    pcm[i * 2] = (byte) (v & 0xff);
                    pcm[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
                }
                AudioBlock ab = new AudioBlock();
                ab.nStreamID = 0;
                ab.nSampleRate = sampleRate;
                ab.nChannels = 1;
                ab.nSamples = samples;
                ab.uSampleIndex = (int) (voiceBlockIndex & 0x3fffffff);
                ab.uStreamTypes = StreamType.STREAMTYPE_VOICE;
                ab.lpRawAudio = pcm;
                voiceBlockIndex += samples;
                ttclient.insertAudioBlock(ab);
            } catch (Throwable ignored) {
            }
        }
    }

    private void stopVoiceEffects() {
        VoiceFxMic mic = voiceFxMic;
        voiceFxMic = null;
        if (mic != null) {
            mic.stop();
        }
        synchronized (voiceFxLock) {
            if (ttclient != null) {
                try {
                    AudioBlock end = new AudioBlock();
                    end.nSamples = 0;
                    ttclient.insertAudioBlock(end);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void showVoiceEffectDialog() {
        final String[] keys = SettingsStore.VOICE_EFFECT_KEYS;
        final String[] labels = SettingsStore.VOICE_EFFECT_LABELS;
        int checked = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(settings.voiceEffect)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Voice Effects")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.voiceEffect = keys[which];
                    settings.save();
                    updateCallButtons();
                    if (voiceOn) {
                        stopVoice();
                        startVoice();
                    }
                    dialog.dismiss();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void stopVoice() {
        stopVoiceEffects();
        if (ttclient != null && voiceOn) {
            try {
                ttclient.enableVoiceTransmission(false);
            } catch (Throwable ignored) {
            }
            try {
                ttclient.closeSoundInputDevice();
            } catch (Throwable ignored) {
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
            initAudioDevices();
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
        micButton.setContentDescription(voiceOn ? "Microphone on" : "Microphone off");
    }

    private void updateDeafenButton() {
        deafenButton.setBackgroundResource(deafened ? R.drawable.bg_round_red : R.drawable.bg_round_off);
        deafenButton.setColorFilter(0xFFFFFFFF);
        deafenButton.setContentDescription(deafened ? "Deafen on" : "Deafen off");
    }

    private void updateCallButtons() {
        if (cameraButton != null) {
            cameraButton.setBackgroundResource(cameraOn
                    ? R.drawable.bg_round_on : R.drawable.bg_round_off);
            cameraButton.setColorFilter(cameraOn ? 0xFF202124 : 0xFFFFFFFF);
            cameraButton.setContentDescription(cameraOn ? "Camera on" : "Camera off");
        }
        if (screenButton != null) {
            screenButton.setBackgroundResource(screenSharing
                    ? R.drawable.bg_round_on : R.drawable.bg_round_off);
            screenButton.setColorFilter(screenSharing ? 0xFF202124 : 0xFFFFFFFF);
            screenButton.setContentDescription(screenSharing
                    ? "Screen sharing on" : "Screen sharing off");
        }
        if (voiceFxButton != null) {
            boolean fxOn = !VoiceFx.isNormal(settings.voiceEffect);
            voiceFxButton.setBackgroundResource(fxOn
                    ? R.drawable.bg_round_on : R.drawable.bg_round_off);
            voiceFxButton.setColorFilter(fxOn ? 0xFF202124 : 0xFFFFFFFF);
            String fxLabel = "Normal";
            for (int i = 0; i < SettingsStore.VOICE_EFFECT_KEYS.length; i++) {
                if (SettingsStore.VOICE_EFFECT_KEYS[i].equals(settings.voiceEffect)) {
                    fxLabel = SettingsStore.VOICE_EFFECT_LABELS[i];
                    break;
                }
            }
            voiceFxButton.setContentDescription("Voice effects: " + fxLabel);
        }
        if (handButton != null) {
            handButton.setBackgroundResource(handRaised
                    ? R.drawable.bg_round_on : R.drawable.bg_round_off);
            handButton.setColorFilter(handRaised ? 0xFF202124 : 0xFFFFFFFF);
            handButton.setContentDescription(handRaised ? "Lower hand" : "Raise hand");
        }
        if (handStatus != null) {
            handStatus.setVisibility(handRaised ? View.VISIBLE : View.GONE);
        }
    }

    // ---- Camera transmission (SDK video capture, like TeamTalk Android) ----

    /** Shows a note if the TeamTalk library lists no real camera (I420 device). */
    private void showCameraUnsupported() {
        new AlertDialog.Builder(this)
                .setTitle("Camera video")
                .setMessage("No usable camera was found on this phone. "
                        + "Use Share Screen to show your phone screen for now.")
                .setPositiveButton("OK", null)
                .show();
    }

    private void toggleCamera() {
        if (ttclient == null) {
            return;
        }
        if (cameraOn) {
            stopCamera();
            return;
        }
        if (!loggedIn || myChannelId <= 0) {
            Toast.makeText(this, "Join a channel first.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        if (firstRealCameraDevice() == null) {
            showCameraUnsupported();
            return;
        }
        startCamera();
    }

    /**
     * Returns a camera device that gives real video frames (I420), or null.
     * The front camera is used first, like TeamTalk Android does.
     */
    private VideoCaptureDevice firstRealCameraDevice() {
        try {
            Vector<VideoCaptureDevice> devs = new Vector<>();
            TeamTalkBase.getVideoCaptureDevices(devs);
            if (devs != null) {
                VideoCaptureDevice first = null;
                for (VideoCaptureDevice d : devs) {
                    if (d == null || d.videoFormats == null) {
                        continue;
                    }
                    boolean real = false;
                    for (VideoFormat f : d.videoFormats) {
                        if (f != null && f.picFourCC == FourCC.FOURCC_I420) {
                            real = true;
                            break;
                        }
                    }
                    if (!real) {
                        continue;
                    }
                    String name = d.szDeviceName == null ? "" : d.szDeviceName.toLowerCase();
                    if (name.contains("front") || name.contains("selfie")) {
                        return d;
                    }
                    if (first == null) {
                        first = d;
                    }
                }
                return first;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void startCamera() {
        if (ttclient == null || !loggedIn || myChannelId <= 0) {
            return;
        }
        try {
            Channel ch = channels.get(myChannelId);
            if (ch != null && !isUserTransmitAllowed(ch, ttclient.getMyUserID(),
                    StreamType.STREAMTYPE_VIDEOCAPTURE)) {
                Toast.makeText(this, "This channel does not allow camera video.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            VideoCaptureDevice dev = firstRealCameraDevice();
            if (dev == null) {
                showCameraUnsupported();
                return;
            }
            VideoFormat fmt = pickVideoFormat(dev);
            // Android needs the camera foreground service type before the camera opens.
            CallService.setCameraOn(this, true);
            if (!CallService.isActive()) {
                CallService.start(this, serverLabel);
                handler.postDelayed(() -> openCamera(dev, fmt), 500);
                return;
            }
            openCamera(dev, fmt);
        } catch (Throwable t) {
            Toast.makeText(this, "Camera failed: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
            stopCamera();
        }
    }

    private void openCamera(VideoCaptureDevice dev, VideoFormat fmt) {
        if (ttclient == null || !loggedIn || myChannelId <= 0 || cameraOn) {
            CallService.setCameraOn(this, false);
            return;
        }
        try {
            if (!ttclient.initVideoCaptureDevice(dev.szDeviceID, fmt)) {
                CallService.setCameraOn(this, false);
                Toast.makeText(this, "Camera could not start.", Toast.LENGTH_LONG).show();
                return;
            }
            // Same VP8 defaults as the official TeamTalk Android app: 256 kbit/s, realtime.
            VideoCodec codec = new VideoCodec(true);
            if (!ttclient.startVideoCaptureTransmission(codec)) {
                try {
                    ttclient.closeVideoCaptureDevice();
                } catch (Throwable ignored) {
                }
                CallService.setCameraOn(this, false);
                Toast.makeText(this, "Camera send could not start.", Toast.LENGTH_LONG).show();
                return;
            }
            cameraOn = true;
            appendChat("[camera] Camera is on");
            updateCallButtons();
            rebuildMediaPage();
            scheduleRebuild();
            handler.postDelayed(this::verifyCameraStarted, 3000);
        } catch (Throwable t) {
            Toast.makeText(this, "Camera failed: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
            stopCamera();
        }
    }

    /** Turns the camera state off if the TeamTalk library did not keep video capture on. */
    private void verifyCameraStarted() {
        if (!cameraOn || ttclient == null) {
            return;
        }
        int flags = 0;
        try {
            flags = ttclient.getFlags();
        } catch (Throwable ignored) {
        }
        boolean tx = (flags & ClientFlag.CLIENT_TX_VIDEOCAPTURE) != 0;
        if (!tx) {
            stopCamera();
            appendChat("[camera] Camera could not start: the server did not accept camera video");
            Toast.makeText(this, "Camera could not start. The server did not accept camera video.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void stopCamera() {
        boolean was = cameraOn;
        cameraOn = false;
        if (ttclient != null) {
            try {
                if ((ttclient.getFlags() & ClientFlag.CLIENT_TX_VIDEOCAPTURE) != 0) {
                    ttclient.stopVideoCaptureTransmission();
                }
            } catch (Throwable ignored) {
            }
            try {
                if ((ttclient.getFlags() & ClientFlag.CLIENT_VIDEOCAPTURE_READY) != 0) {
                    ttclient.closeVideoCaptureDevice();
                }
            } catch (Throwable ignored) {
            }
        }
        CallService.setCameraOn(this, false);
        if (was) {
            appendChat("[camera] Camera is off");
            updateCallButtons();
            rebuildMediaPage();
            scheduleRebuild();
        }
    }

    // ---- Watching another user's camera ----

    private static void convertBgraToRgba(byte[] buffer) {
        if (buffer == null) {
            return;
        }
        for (int i = 0; i + 3 < buffer.length; i += 4) {
            byte b = buffer[i];
            buffer[i] = buffer[i + 2];
            buffer[i + 2] = b;
            buffer[i + 3] = (byte) 0xFF;
        }
    }

    /** Opens a live view of another user's camera. */
    private void showUserVideo(User u) {
        if (u == null) {
            return;
        }
        showVideoWindow(u.nUserID, displayName(u));
    }

    /** Opens a camera view. A user ID of 0 shows my own camera preview. */
    private void showVideoWindow(int uid, String name) {
        if (ttclient == null) {
            return;
        }
        if (videoDialog != null) {
            try {
                videoDialog.dismiss();
            } catch (Throwable ignored) {
            }
            stopWatchingUserVideo();
        }
        videoTargetId = uid;
        videoTargetName = name == null ? "" : name;
        videoLastFrameAt = SystemClock.elapsedRealtime();
        videoBitmap = null;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(12), dp(12), dp(8));

        ImageView image = new ImageView(this);
        image.setBackgroundColor(0xFF000000);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("Camera video: " + videoTargetName);
        box.addView(image, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
        videoImageView = image;

        TextView status = new TextView(this);
        status.setText("Waiting for camera video...");
        status.setTextColor(0xFFAAAAAA);
        status.setTextSize(13);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(10), 0, 0);
        box.addView(status);
        videoStatusView = status;

        if (uid > 0) {
            try {
                ttclient.doSubscribe(uid, Subscription.SUBSCRIBE_VIDEOCAPTURE);
            } catch (Throwable ignored) {
            }
        }
        videoDialog = new AlertDialog.Builder(this)
                .setTitle("Camera - " + videoTargetName)
                .setView(box)
                .setPositiveButton("Close", null)
                .setOnDismissListener(d -> stopWatchingUserVideo())
                .create();
        videoDialog.show();
        handler.removeCallbacks(videoTick);
        handler.post(videoTick);
    }

    /** Reads the newest camera frame of a user and turns it into a Bitmap. */
    private Bitmap readUserVideoBitmap(int uid, Bitmap reuse) {
        if (ttclient == null || uid < 0) {
            return null;
        }
        try {
            VideoFrame frame = null;
            VideoFrame next;
            while ((next = ttclient.acquireUserVideoCaptureFrame(uid)) != null) {
                frame = next;
            }
            if (frame == null || frame.frameBuffer == null
                    || frame.nWidth <= 0 || frame.nHeight <= 0
                    || frame.frameBuffer.length < frame.nWidth * frame.nHeight * 4) {
                return null;
            }
            convertBgraToRgba(frame.frameBuffer);
            Bitmap bmp = reuse;
            if (bmp == null || bmp.getWidth() != frame.nWidth
                    || bmp.getHeight() != frame.nHeight) {
                bmp = Bitmap.createBitmap(frame.nWidth, frame.nHeight,
                        Bitmap.Config.ARGB_8888);
            }
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(frame.frameBuffer));
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Takes the newest camera frame of the watched user and shows it. */
    private void pumpUserVideo() {
        if (videoDialog == null || videoImageView == null) {
            return;
        }
        Bitmap bmp = readUserVideoBitmap(videoTargetId, videoBitmap);
        if (bmp == null) {
            if (videoStatusView != null
                    && SystemClock.elapsedRealtime() - videoLastFrameAt > 3000) {
                videoStatusView.setVisibility(View.VISIBLE);
                videoStatusView.setText("No video yet. The camera may be off.");
            }
            return;
        }
        videoBitmap = bmp;
        videoLastFrameAt = SystemClock.elapsedRealtime();
        videoImageView.setImageBitmap(bmp);
        if (videoStatusView != null) {
            videoStatusView.setVisibility(View.GONE);
        }
    }

    private void stopWatchingUserVideo() {
        handler.removeCallbacks(videoTick);
        int uid = videoTargetId;
        String uname = videoTargetName;
        videoTargetId = 0;
        videoTargetName = "";
        videoDialog = null;
        videoImageView = null;
        videoStatusView = null;
        videoBitmap = null;
        if (uid > 0 && ttclient != null && loggedIn) {
            try {
                User u = users.get(uid);
                String name = u != null ? u.szUsername : uname;
                int mask = settings.userSubscriptionMask(host, tcpPort,
                        name == null ? "" : name);
                if ((mask & Subscription.SUBSCRIBE_VIDEOCAPTURE) == 0) {
                    ttclient.doUnsubscribe(uid, Subscription.SUBSCRIBE_VIDEOCAPTURE);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ---- Live cameras on the People page ----

    private void refreshLiveVideosLayout() {
        if (liveVideoBox == null || liveVideoScroll == null) {
            return;
        }
        int myId = ttclient != null ? ttclient.getMyUserID() : 0;
        List<Integer> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (cameraOn) {
            ids.add(0);
            names.add("You");
        }
        if (myChannelId > 0) {
            for (User u : usersInChannel(myChannelId)) {
                if (u.nUserID != myId
                        && (u.uUserState & UserState.USERSTATE_VIDEOCAPTURE) != 0) {
                    ids.add(u.nUserID);
                    names.add(displayName(u));
                }
            }
        }
        if (!ids.equals(liveVideoIds)) {
            liveVideoIds.clear();
            liveVideoIds.addAll(ids);
            liveVideoViews.clear();
            liveVideoBitmaps.clear();
            liveVideoBox.removeAllViews();
            for (int i = 0; i < ids.size(); i++) {
                addLiveVideoTile(ids.get(i), names.get(i));
            }
        }
        if (ids.isEmpty()) {
            liveVideoScroll.setVisibility(View.GONE);
            stopLiveVideos();
        } else {
            liveVideoScroll.setVisibility(View.VISIBLE);
            startLiveVideos();
        }
    }

    private void addLiveVideoTile(final int uid, String label) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(4), 0, dp(4), dp(2));
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(170),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(0xFFE0E0E0);
        name.setTextSize(12);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(name);

        ImageView image = new ImageView(this);
        image.setBackgroundColor(0xFF000000);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("Camera video: " + label);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(162), dp(120));
        ilp.topMargin = dp(2);
        tile.addView(image, ilp);

        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setContentDescription("Camera video: " + label + ". Tap to open.");
        tile.setOnClickListener(v -> {
            if (uid == 0) {
                showVideoWindow(0, "Your camera");
            } else {
                User live = users.get(uid);
                if (live != null) {
                    showUserVideo(live);
                }
            }
        });
        liveVideoBox.addView(tile);
        liveVideoViews.put(uid, image);
        if (uid > 0) {
            try {
                ttclient.doSubscribe(uid, Subscription.SUBSCRIBE_VIDEOCAPTURE);
            } catch (Throwable ignored) {
            }
        }
    }

    private void startLiveVideos() {
        if (liveVideoRunning || !activityResumed || currentTab != 2) {
            return;
        }
        liveVideoRunning = true;
        handler.removeCallbacks(liveVideoTick);
        handler.post(liveVideoTick);
    }

    private void stopLiveVideos() {
        liveVideoRunning = false;
        handler.removeCallbacks(liveVideoTick);
    }

    private void updateLiveVideos() {
        if (ttclient == null || liveVideoIds.isEmpty()) {
            return;
        }
        for (int uid : new ArrayList<>(liveVideoIds)) {
            ImageView image = liveVideoViews.get(uid);
            if (image == null) {
                continue;
            }
            Bitmap bmp = readUserVideoBitmap(uid, liveVideoBitmaps.get(uid));
            if (bmp != null) {
                liveVideoBitmaps.put(uid, bmp);
                image.setImageBitmap(bmp);
            }
        }
    }

    // ---- Direct message notifications ----

    private static final String DM_CHANNEL = "collidertalk_direct_messages";
    private static final String DM_NOTIFICATION_TAG = "collidertalk_direct_message";

    private void notifyDirectMessage(int fromUserId, String senderName, String text) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) {
                return;
            }
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(DM_CHANNEL,
                        "Direct messages", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Shows when another user sends you a direct message");
                ch.enableVibration(false);
                ch.setVibrationPattern(null);
                ch.enableLights(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(this, ServerActivity.class);
            if (getIntent() != null) {
                open.putExtras(getIntent());
            }
            open.putExtra("open_private_user", fromUserId);
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 20000 + fromUserId, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String shortText = text == null ? "" : text.replace("\n", " ").trim();
            Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, DM_CHANNEL)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_chat)
                    .setContentTitle("New message from " + senderName)
                    .setContentText(shortText.isEmpty() ? "Direct message" : shortText)
                    .setStyle(new Notification.BigTextStyle().bigText(shortText))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PRIVATE);
            nm.notify(DM_NOTIFICATION_TAG, fromUserId, b.build());
        } catch (Throwable ignored) {
        }
    }

    private void cancelDirectMessageNotification(int userId) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(DM_NOTIFICATION_TAG, userId);
            }
        } catch (Throwable ignored) {
        }
    }

    private VideoFormat pickVideoFormat(VideoCaptureDevice dev) {
        boolean portrait = getResources().getConfiguration().orientation
                != android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int targetW = portrait ? 480 : 640;
        int targetH = portrait ? 640 : 480;
        int targetFps = 15;
        VideoFormat best = null;
        int bestScore = Integer.MAX_VALUE;
        if (dev != null && dev.videoFormats != null) {
            for (VideoFormat fmt : dev.videoFormats) {
                if (fmt == null || fmt.picFourCC != FourCC.FOURCC_I420
                        || fmt.nWidth <= 0 || fmt.nHeight <= 0) {
                    continue;
                }
                int fps = fmt.nFPS_Denominator > 0
                        ? (fmt.nFPS_Numerator / fmt.nFPS_Denominator) : targetFps;
                boolean fmtPortrait = fmt.nHeight > fmt.nWidth;
                int penalty = 0;
                if (fmtPortrait != portrait) {
                    penalty += 20000;
                }
                if (Math.max(fmt.nWidth, fmt.nHeight) > 640) {
                    penalty += 10000;
                }
                if ((fmt.nWidth % 16) != 0 || (fmt.nHeight % 16) != 0) {
                    penalty += 200;
                }
                int score = penalty + Math.abs(fmt.nWidth - targetW)
                        + Math.abs(fmt.nHeight - targetH)
                        + Math.abs(fps - targetFps) * 10;
                if (score < bestScore) {
                    bestScore = score;
                    best = fmt;
                }
            }
        }
        if (best != null) {
            return best;
        }
        VideoFormat fallback = new VideoFormat();
        fallback.nWidth = targetW;
        fallback.nHeight = targetH;
        fallback.nFPS_Numerator = targetFps;
        fallback.nFPS_Denominator = 1;
        fallback.picFourCC = FourCC.FOURCC_I420;
        return fallback;
    }

    // ---- Screen sharing (Android MediaProjection to TeamTalk desktop stream) ----

    private void toggleScreenShare() {
        if (screenSharing) {
            stopScreenShare();
            return;
        }
        if (ttclient == null || !loggedIn || myChannelId <= 0) {
            Toast.makeText(this, "Join a channel first.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                Toast.makeText(this, "Screen sharing is not available on this phone.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_CAPTURE);
        } catch (Throwable t) {
            Toast.makeText(this, "Screen sharing could not start: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startScreenShare(int resultCode, Intent data) {
        CallService.setScreenOn(this, true);
        if (!CallService.isActive()) {
            CallService.start(this, serverLabel);
            handler.postDelayed(() -> beginScreenShare(resultCode, data), 800);
            return;
        }
        beginScreenShare(resultCode, data);
    }

    private void beginScreenShare(int resultCode, Intent data) {
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                CallService.setScreenOn(this, false);
                return;
            }
            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) {
                CallService.setScreenOn(this, false);
                Toast.makeText(this, "Screen sharing could not start.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            // Android 14 and newer require the callback before the virtual display.
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    stopScreenShare();
                }
            }, handler);
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int dw = 640;
            int dh = Math.max(2, Math.round(dm.heightPixels
                    * (dw / (float) Math.max(1, dm.widthPixels))));
            dh &= ~1;
            screenReader = ImageReader.newInstance(dw, dh, PixelFormat.RGBA_8888, 2);
            screenReader.setOnImageAvailableListener(this::onScreenFrame, handler);
            virtualDisplay = mediaProjection.createVirtualDisplay("ColliderTalk",
                    dw, dh, Math.max(1, dm.densityDpi),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    screenReader.getSurface(), null, handler);
            screenSharing = true;
            lastScreenFrameAt = 0;
            appendChat("[screen] Screen sharing started");
            updateCallButtons();
            rebuildMediaPage();
        } catch (Throwable t) {
            stopScreenShare();
            Toast.makeText(this, "Screen sharing could not start: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void onScreenFrame(ImageReader reader) {
        Image img = null;
        try {
            img = reader.acquireLatestImage();
            if (img == null || !screenSharing || ttclient == null) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastScreenFrameAt < 200) {
                return;
            }
            lastScreenFrameAt = now;
            Image.Plane plane = img.getPlanes()[0];
            java.nio.ByteBuffer buf = plane.getBuffer();
            int w = img.getWidth();
            int h = img.getHeight();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            byte[] out = new byte[w * h * 4];
            buf.rewind();
            int limit = buf.limit();
            for (int y = 0; y < h; y++) {
                int rowStart = y * rowStride;
                for (int x = 0; x < w; x++) {
                    int si = rowStart + x * pixelStride;
                    if (si + 3 >= limit) {
                        break;
                    }
                    int di = (y * w + x) * 4;
                    // ImageReader gives RGBA. TeamTalk BMP_RGB32 wants BGRA.
                    out[di] = buf.get(si + 2);
                    out[di + 1] = buf.get(si + 1);
                    out[di + 2] = buf.get(si);
                    out[di + 3] = buf.get(si + 3);
                }
            }
            DesktopWindow dw = new DesktopWindow();
            dw.nWidth = w;
            dw.nHeight = h;
            dw.bmpFormat = BitmapFormat.BMP_RGB32;
            dw.nBytesPerLine = w * 4;
            dw.nSessionID = 0;
            dw.nProtocol = DesktopProtocol.DESKTOPPROTOCOL_ZLIB_1;
            dw.frameBuffer = out;
            ttclient.sendDesktopWindow(dw, BitmapFormat.BMP_RGB32);
        } catch (Throwable ignored) {
        } finally {
            if (img != null) {
                try {
                    img.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void stopScreenShare() {
        boolean was = screenSharing;
        screenSharing = false;
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (screenReader != null) {
                screenReader.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (mediaProjection != null) {
                mediaProjection.stop();
            }
        } catch (Throwable ignored) {
        }
        virtualDisplay = null;
        screenReader = null;
        mediaProjection = null;
        if (ttclient != null && was) {
            try {
                ttclient.closeDesktopWindow();
            } catch (Throwable ignored) {
            }
        }
        if (was) {
            CallService.setScreenOn(this, false);
            appendChat("[screen] Screen sharing stopped");
            updateCallButtons();
            rebuildMediaPage();
        }
    }

    // ---- Raise hand (ColliderTalk clients share it with a CTHAND custom message) ----

    private void toggleHand() {
        if (ttclient == null || !loggedIn) {
            return;
        }
        if (myChannelId <= 0) {
            Toast.makeText(this, "Join a channel first.", Toast.LENGTH_SHORT).show();
            return;
        }
        handRaised = !handRaised;
        int myId = ttclient.getMyUserID();
        if (handRaised) {
            raisedHands.add(myId);
        } else {
            raisedHands.remove(myId);
        }
        sendHandState(handRaised);
        appendChat(handRaised ? "[hand] You raised your hand"
                : "[hand] You lowered your hand");
        updateCallButtons();
        rebuildAll();
    }

    private void sendHandState(boolean raised) {
        if (ttclient == null || !loggedIn) {
            return;
        }
        int myId = ttclient.getMyUserID();
        for (User u : new ArrayList<>(users.values())) {
            if (u.nUserID == myId || !isColliderTalkClient(u)) {
                continue;
            }
            try {
                TextMessage m = new TextMessage();
                m.nMsgType = TextMsgType.MSGTYPE_CUSTOM;
                m.nToUserID = u.nUserID;
                m.szMessage = HAND_PREFIX + (raised ? "1" : "0");
                ttclient.doTextMessage(m);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoice();
            } else {
                appendChat("[voice] Microphone permission is needed to talk");
            }
        } else if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                appendChat("[camera] Camera permission is needed to share your camera");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SCREEN_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                startScreenShare(resultCode, data);
            }
        } else if (requestCode == REQ_PICK_UPLOAD) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                uploadPickedFile(data.getData());
            }
        } else if (requestCode == REQ_PICK_STREAM) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                startMediaStream(data.getData());
            }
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
        try {
            ttclient.setSoundOutputVolume(
                    Math.max(0, Math.min(SoundLevel.SOUND_VOLUME_MAX, volume)));
        } catch (Throwable ignored) {
        }
    }

    /** WebRTC audio processing from the TeamTalk SDK: echo canceller, noise suppression, AGC. */
    private void applyAudioProcessing() {
        if (ttclient == null) {
            return;
        }
        try {
            if (settings.echoCancellation || settings.denoise || settings.agc) {
                AudioPreprocessor ap = new AudioPreprocessor(
                        AudioPreprocessorType.WEBRTC_AUDIOPREPROCESSOR, true);
                ap.webrtc.echocanceller.bEnable = settings.echoCancellation;
                ap.webrtc.noisesuppression.bEnable = settings.denoise;
                ap.webrtc.noisesuppression.nLevel = 2;
                ap.webrtc.gaincontroller2.bEnable = settings.agc;
                ttclient.setSoundInputPreprocess(ap);
            } else {
                ttclient.setSoundInputPreprocess(new AudioPreprocessor());
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Starts the sound output with the normal phone speaker, like TeamTalk X and TeamTalk Plus.
     * Input and output are separate devices. The old duplex voice-call mode stopped the speaker.
     */
    private void initAudioDevices() {
        if (ttclient == null) {
            return;
        }
        try {
            if ((ttclient.getFlags() & ClientFlag.CLIENT_SNDOUTPUT_READY) == 0) {
                boolean ok = ttclient.initSoundOutputDevice(outputDeviceId());
                appendChat(ok ? "[voice] Sound output ready"
                        : "[voice] Sound output could not start");
            }
        } catch (Throwable t) {
            appendChat("[voice] Sound output error: " + t.getMessage());
        }
        applyOutputSettings();
    }

    private void closeAudio() {
        if (ttclient == null) {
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
        if (currentTab == 2) {
            refreshLiveVideosLayout();
        } else if (currentTab == 4) {
            rebuildMediaPage();
        } else if (currentTab == 5) {
            rebuildFilesPage();
        }
    }

    /** Coalesces many user-state events into one rebuild. */
    private void scheduleRebuild() {
        if (rebuildScheduled) {
            return;
        }
        rebuildScheduled = true;
        handler.postDelayed(() -> {
            rebuildScheduled = false;
            rebuildAll();
        }, 120);
    }

    private int countUsersDeep(int channelId) {
        int n = 0;
        for (User u : users.values()) {
            if (u.nChannelID == channelId) {
                n++;
            }
        }
        for (Channel child : childChannels(channelId)) {
            n += countUsersDeep(child.nChannelID);
        }
        return n;
    }

    private String channelPopulation(Channel c) {
        int direct = usersInChannel(c.nChannelID).size();
        int deep = countUsersDeep(c.nChannelID);
        int shown = deep > direct ? deep : direct;
        if (c.nMaxUsers > 0) {
            return " (" + shown + "/" + c.nMaxUsers + ")";
        }
        return " (" + shown + ")";
    }

    /** TeamTalk Plus style channel browser: back row, users here, child channels with Join. */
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
        int rootId = 0;
        for (Channel c : rootChannels()) {
            rootId = c.nChannelID;
            break;
        }
        if (browseChannelId <= 0 || !channels.containsKey(browseChannelId)) {
            if (myChannelId > 0 && channels.containsKey(myChannelId)) {
                browseChannelId = myChannelId;
            } else {
                browseChannelId = rootId;
            }
        }
        int myId = ttclient.getMyUserID();
        Channel current = browseChannelId > 0 ? channels.get(browseChannelId) : null;

        if (current == null) {
            // Root level: list all top channels.
            for (Channel c : rootChannels()) {
                addChannelRow(c, myId);
            }
            return;
        }

        if (current.nParentID != 0 && channels.containsKey(current.nParentID)) {
            addChannelBackRow(current);
        } else if (browseChannelId != rootId) {
            addChannelBackRow(current);
        }

        // Header of the current channel with a Join button when not joined.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(8), dp(8), dp(8));
        header.setBackgroundResource(R.drawable.bg_list_item);
        LinearLayout hMid = new LinearLayout(this);
        hMid.setOrientation(LinearLayout.VERTICAL);
        hMid.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hName = new TextView(this);
        boolean here = current.nChannelID == myChannelId;
        hName.setText(channelPrefix(current) + current.szName + "  " + channelPopulation(current));
        hName.setTextColor(here ? 0xFF00D4AA : 0xFFFFFFFF);
        hName.setTextSize(15);
        hName.setTypeface(null, Typeface.BOLD);
        hMid.addView(hName);
        if (!TextUtils.isEmpty(current.szTopic)) {
            TextView hTopic = new TextView(this);
            hTopic.setText(current.szTopic);
            hTopic.setTextColor(0xFF888888);
            hTopic.setTextSize(11);
            hTopic.setSingleLine(true);
            hTopic.setEllipsize(TextUtils.TruncateAt.END);
            hMid.addView(hTopic);
        }
        header.addView(hMid);
        if (!here) {
            TextView join = new TextView(this);
            join.setText("Join");
            join.setTextColor(0xFFFFFFFF);
            join.setTextSize(12);
            join.setTypeface(null, Typeface.BOLD);
            join.setBackgroundResource(R.drawable.bg_btn_accent);
            join.setPadding(dp(14), dp(6), dp(14), dp(6));
            join.setOnClickListener(v -> joinChannel(current));
            header.addView(join);
        } else {
            TextView in = new TextView(this);
            in.setText("Joined");
            in.setTextColor(0xFF00D4AA);
            in.setTextSize(11);
            header.addView(in);
        }
        channelList.addView(header);

        List<User> here_users = usersInChannel(current.nChannelID);
        if (!here_users.isEmpty()) {
            TextView usersTitle = new TextView(this);
            usersTitle.setText("People here");
            usersTitle.setTextColor(0xFF888888);
            usersTitle.setTextSize(11);
            usersTitle.setPadding(dp(12), dp(10), dp(12), dp(4));
            channelList.addView(usersTitle);
            for (User u : here_users) {
                addMemberRow(u, 0, myId);
            }
        }

        List<Channel> kids = childChannels(current.nChannelID);
        if (!kids.isEmpty()) {
            TextView chTitle = new TextView(this);
            chTitle.setText("Channels");
            chTitle.setTextColor(0xFF888888);
            chTitle.setTextSize(11);
            chTitle.setPadding(dp(12), dp(10), dp(12), dp(4));
            channelList.addView(chTitle);
            for (Channel ch : kids) {
                addChannelRow(ch, myId);
            }
        }
    }

    private void addChannelBackRow(final Channel current) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackgroundResource(R.drawable.bg_list_item);
        Channel parent = channels.get(current.nParentID);
        String label = parent != null ? "\u2190 " + parent.szName : "\u2190 All channels";
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFF00D4AA);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        row.addView(tv);
        row.setOnClickListener(v -> {
            browseChannelId = parent != null ? parent.nChannelID : 0;
            rebuildChannelList();
        });
        channelList.addView(row);
    }

    private void addChannelRow(final Channel c, int myId) {
        if (c == null) {
            return;
        }
        boolean active = c.nChannelID == myChannelId;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(10), dp(8), dp(8), dp(8));
        row.setBackgroundResource(active ? R.drawable.bg_channel_active : R.drawable.bg_list_item);

        TextView icon = new TextView(this);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT));
        icon.setGravity(Gravity.CENTER);
        icon.setText(channelPrefix(c).trim());
        icon.setTextSize(16);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = new TextView(this);
        name.setText(c.szName + channelPopulation(c));
        name.setTextColor(active ? 0xFF00D4AA : 0xFFE0E0E0);
        name.setTextSize(14);
        name.setTypeface(null, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(name);
        TextView topic = new TextView(this);
        topic.setText(TextUtils.isEmpty(c.szTopic) ? "No topic" : c.szTopic);
        topic.setTextColor(0xFF888888);
        topic.setTextSize(11);
        topic.setSingleLine(true);
        topic.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(topic);
        row.addView(mid);

        TextView join = new TextView(this);
        join.setText(active ? "Joined" : "Join");
        join.setTextColor(active ? 0xFF00D4AA : 0xFFFFFFFF);
        join.setTextSize(12);
        join.setTypeface(null, Typeface.BOLD);
        if (!active) {
            join.setBackgroundResource(R.drawable.bg_btn_accent);
        }
        join.setPadding(dp(12), dp(6), dp(12), dp(6));
        join.setOnClickListener(v -> {
            if (!active) {
                joinChannel(c);
            }
        });
        row.addView(join);

        row.setOnClickListener(v -> {
            browseChannelId = c.nChannelID;
            rebuildChannelList();
        });
        row.setOnLongClickListener(v -> {
            showChannelOptions(c);
            return true;
        });
        channelList.addView(row);
    }

    private void addMemberRow(User u, int depth, int myId) {
        boolean isMe = myId > 0 && u.nUserID == myId;
        String raw = displayName(u).trim();
        if (raw.isEmpty()) {
            raw = "?";
        }
        boolean hand = raisedHands.contains(u.nUserID) || (isMe && handRaised);
        boolean muted = (u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0;
        boolean talking = isMe ? (voiceOn && !deafened)
                : ((u.uUserState & UserState.USERSTATE_VOICE) != 0);
        String name = raw + (isMe ? " (you)" : "") + (hand ? "  \u270B" : "");
        String prefix = talking ? "\uD83D\uDD0A " : (muted ? "\uD83D\uDD07 " : "\u2022 ");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        row.setPadding(dp(12), dp(4), dp(8), dp(4));
        row.setBackgroundResource(R.drawable.bg_list_item);

        int sz = dp(28);
        Bitmap bmp = memberAvatar(u, raw, isMe);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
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
            g.setColor(MEMBER_AVATAR_COLORS[Math.abs(sum) % MEMBER_AVATAR_COLORS.length]);
            av.setBackground(g);
            av.setGravity(Gravity.CENTER);
            av.setText(raw.substring(0, 1).toUpperCase(Locale.ROOT));
            av.setTextColor(0xFFFFFFFF);
            av.setTextSize(12);
            av.setTypeface(null, Typeface.BOLD);
            row.addView(av);
        }

        TextView tv = new TextView(this);
        tv.setText(prefix + name);
        tv.setContentDescription(raw + (isMe ? ", you" : "")
                + (hand ? ", hand raised" : "")
                + (talking ? ", speaking" : (muted ? ", muted" : "")));
        tv.setTextSize(13);
        tv.setTextColor(isMe ? 0xFF00D4AA : 0xFFCCCCCC);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(8);
        tv.setLayoutParams(lp);
        row.addView(tv);

        row.setOnLongClickListener(v -> {
            showUserOptions(u);
            return true;
        });
        if (!isMe) {
            row.setOnClickListener(v -> showUserProperties(u));
            ImageButton msg = new ImageButton(this);
            int bs = dp(34);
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
        if (isMe) {
            sb.append("\nCamera: ").append(cameraOn ? "On" : "Off");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(displayName(u) + (isMe ? " (you)" : ""))
                .setMessage(sb.toString())
                .setPositiveButton("Close", null);
        if (isMe) {
            if (cameraOn) {
                b.setNegativeButton("View my camera", (d, w) -> showVideoWindow(0, "Your camera"));
            }
        } else {
            b.setNeutralButton("Message", (d, w) -> openPrivateWith(u));
            if ((u.uUserState & UserState.USERSTATE_VIDEOCAPTURE) != 0) {
                b.setNegativeButton("Watch camera", (d, w) -> showUserVideo(u));
            }
        }
        b.show();
    }

    private Bitmap memberAvatar(User u, String rawName, boolean isMe) {
        String uname = (u != null && !TextUtils.isEmpty(u.szUsername)) ? u.szUsername : rawName;
        String key = isMe ? "me" : "u:" + Avatars.safeName(uname);
        if (channelAvatars.containsKey(key)) {
            return channelAvatars.get(key);
        }
        Bitmap bmp = null;
        try {
            File f = isMe ? Avatars.profileFile(this)
                    : Avatars.avatarFile(this, uname);
            if (f.isFile()) {
                bmp = Avatars.decodeFile(f.getAbsolutePath());
            }
        } catch (Throwable ignored) {
        }
        channelAvatars.put(key, bmp);
        return bmp;
    }

    /** Tap a person to open the private chat page, like TeamTalk Plus. */
    private void openPrivateWith(User u) {
        if (ttclient == null || u == null) {
            return;
        }
        showTab(3);
        openPrivateChat(u.nUserID);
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
                        setStatus("Joining channel...");
                        ttclient.doJoinChannelByID(c.nChannelID, pwd);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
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
            boolean talking = isMe ? (voiceOn && !deafened)
                    : ((u.uUserState & UserState.USERSTATE_VOICE) != 0);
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

            String label = displayName(u)
                    + ((raisedHands.contains(u.nUserID) || (isMe && handRaised)) ? " \u270B" : "");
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

            boolean hasCamera = isMe ? cameraOn
                    : (u.uUserState & UserState.USERSTATE_VIDEOCAPTURE) != 0;
            int modeBits = u.nStatusMode & 0xFF;
            String modeText = "";
            if ((modeBits & STATUSMODE_AWAY) != 0) {
                modeText = "Away";
            } else if ((modeBits & STATUSMODE_BUSY) != 0) {
                modeText = "Busy";
            } else if ((modeBits & STATUSMODE_QUESTION) != 0) {
                modeText = "Question";
            }
            if (hasCamera) {
                modeText = modeText.isEmpty() ? "Camera on" : modeText + " \u00B7 Camera on";
            }
            if (!modeText.isEmpty()) {
                mode.setVisibility(View.VISIBLE);
                mode.setText(modeText);
            } else {
                mode.setVisibility(View.GONE);
            }

            StringBuilder tileDesc = new StringBuilder(label).append(", ")
                    .append(status.getText());
            if (!TextUtils.isEmpty(u.szStatusMsg)) {
                tileDesc.append(", ").append(u.szStatusMsg);
            }
            if (!modeText.isEmpty()) {
                tileDesc.append(", ").append(modeText);
            }
            if (hasCamera) {
                tileDesc.append(isMe ? ", tap to see your camera" : ", tap to watch");
                tile.setClickable(true);
                tile.setFocusable(true);
                tile.setOnClickListener(v -> {
                    if (isMe) {
                        showVideoWindow(0, "Your camera");
                    } else {
                        User live = users.get(u.nUserID);
                        showUserVideo(live != null ? live : u);
                    }
                });
            }
            tile.setContentDescription(tileDesc.toString());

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
        voiceSeek.setContentDescription("Voice volume");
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
        mediaSeek.setContentDescription("Media file volume");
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

    // ---- Media, Files and Streaming pages (TeamTalk X style) ----

    private void rebuildMediaPage() {
        if (mediaList == null) {
            return;
        }
        mediaList.removeAllViews();
        int myId = ttclient != null ? ttclient.getMyUserID() : 0;
        int shown = 0;
        if (myChannelId <= 0) {
            addEmptyView(mediaList, "Join a channel to see active media streams.");
            return;
        }
        List<User> list = usersInChannel(myChannelId);
        for (User u : list) {
            boolean isMe = u.nUserID == myId;
            String name = displayName(u);
            boolean cam = isMe ? cameraOn
                    : (u.uUserState & UserState.USERSTATE_VIDEOCAPTURE) != 0;
            boolean desk = isMe ? screenSharing
                    : (u.uUserState & UserState.USERSTATE_DESKTOP) != 0;
            boolean media = isMe ? streamActive
                    : (u.uUserState & UserState.USERSTATE_MEDIAFILE) != 0;
            if (cam) {
                addMediaRow("\uD83C\uDFA5", name, "Camera", isMe, "camera", u.nUserID);
                shown++;
            }
            if (desk) {
                addMediaRow("\uD83D\uDDA5", name, "Screen share", isMe, "screen", u.nUserID);
                shown++;
            }
            if (media) {
                String label = isMe && !TextUtils.isEmpty(streamFileName)
                        ? "Media: " + streamFileName : "Media stream";
                addMediaRow("\uD83C\uDFB5", name, label, isMe, "media", u.nUserID);
                shown++;
            }
        }
        if (shown == 0) {
            addEmptyView(mediaList, "No active streams.\nUse Camera, Share Screen or Streaming to start one.");
        }
    }

    private void addEmptyView(LinearLayout parent, String text) {
        TextView empty = new TextView(this);
        empty.setText(text);
        empty.setTextColor(0xFF888888);
        empty.setTextSize(13);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(40), dp(24), dp(40));
        parent.addView(empty);
    }

    private void addMediaRow(String iconText, String user, String what, boolean mine,
                             final String kind, final int userId) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackgroundResource(R.drawable.bg_list_item);

        TextView icon = new TextView(this);
        icon.setText(iconText);
        icon.setTextSize(20);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(icon);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t1 = new TextView(this);
        t1.setText(user);
        t1.setTextColor(0xFFE0E0E0);
        t1.setTextSize(14);
        t1.setTypeface(null, Typeface.BOLD);
        mid.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText(what);
        t2.setTextColor(0xFF00D4AA);
        t2.setTextSize(12);
        mid.addView(t2);
        row.addView(mid);

        if (!mine && "camera".equals(kind) && userId > 0) {
            TextView watch = new TextView(this);
            watch.setText("Watch camera");
            watch.setTextColor(0xFF00D4AA);
            watch.setTextSize(12);
            watch.setTypeface(null, Typeface.BOLD);
            watch.setBackgroundResource(R.drawable.bg_wa_chip_selected);
            watch.setPadding(dp(12), dp(6), dp(12), dp(6));
            watch.setClickable(true);
            watch.setFocusable(true);
            watch.setContentDescription("Watch camera of " + user);
            watch.setOnClickListener(v -> {
                User live = users.get(userId);
                if (live != null) {
                    showUserVideo(live);
                }
            });
            row.addView(watch);
        } else if (mine) {
            TextView stop = new TextView(this);
            stop.setText("Stop");
            stop.setTextColor(0xFFFFFFFF);
            stop.setTextSize(12);
            stop.setTypeface(null, Typeface.BOLD);
            stop.setBackgroundResource(R.drawable.bg_btn_red);
            stop.setPadding(dp(14), dp(6), dp(14), dp(6));
            stop.setOnClickListener(v -> {
                if ("camera".equals(kind)) {
                    stopCamera();
                } else if ("screen".equals(kind)) {
                    stopScreenShare();
                } else {
                    stopMediaStream(true);
                }
            });
            row.addView(stop);
        }
        mediaList.addView(row);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void refreshRemoteFiles() {
        if (ttclient == null || !loggedIn || myChannelId <= 0) {
            remoteFiles.clear();
            return;
        }
        try {
            RemoteFile[] arr = new RemoteFile[256];
            for (int i = 0; i < arr.length; i++) {
                arr[i] = new RemoteFile();
            }
            dk.bearware.IntPtr count = new dk.bearware.IntPtr(0);
            remoteFiles.clear();
            if (ttclient.getChannelFiles(myChannelId, arr, count)) {
                int n = Math.min(count.getValue(), arr.length);
                for (int i = 0; i < n; i++) {
                    if (arr[i] != null && arr[i].nFileID > 0) {
                        remoteFiles.put(arr[i].nFileID, arr[i]);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void rebuildFilesPage() {
        if (filesList == null) {
            return;
        }
        filesList.removeAllViews();
        if (myChannelId <= 0 || ttclient == null || !loggedIn) {
            addEmptyView(filesList, "Join a channel to see its files.");
            return;
        }
        // Active transfers with progress bars.
        for (FileTransfer ft : new ArrayList<>(fileTransfers.values())) {
            if (ft == null) {
                continue;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackgroundResource(R.drawable.bg_list_item);
            TextView title = new TextView(this);
            title.setText((ft.bInbound ? "\u2B07 " : "\u2B06 ") + ft.szRemoteFileName);
            title.setTextColor(0xFFE0E0E0);
            title.setTextSize(13);
            title.setTypeface(null, Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            int pct = ft.nFileSize > 0
                    ? (int) Math.min(100, ft.nTransferred * 100 / ft.nFileSize) : 0;
            bar.setProgress(pct);
            row.addView(bar);
            TextView info = new TextView(this);
            String state;
            if (ft.nStatus == FileTransferStatus.FILETRANSFER_ACTIVE) {
                state = pct + "%  " + formatBytes(ft.nTransferred) + " / "
                        + formatBytes(ft.nFileSize);
            } else if (ft.nStatus == FileTransferStatus.FILETRANSFER_FINISHED) {
                state = "Done";
            } else {
                state = "Failed / stopped";
            }
            info.setText(state);
            info.setTextColor(0xFF888888);
            info.setTextSize(11);
            row.addView(info);
            if (ft.nStatus == FileTransferStatus.FILETRANSFER_ACTIVE) {
                TextView cancel = new TextView(this);
                cancel.setText("Cancel");
                cancel.setTextColor(0xFFEA4335);
                cancel.setTextSize(11);
                cancel.setOnClickListener(v -> {
                    try {
                        ttclient.cancelFileTransfer(ft.nTransferID);
                    } catch (Throwable ignored) {
                    }
                });
                row.addView(cancel);
            }
            filesList.addView(row);
        }
        // Remote files in this channel, filtered by search.
        boolean any = false;
        for (final RemoteFile rf : remoteFiles.values()) {
            if (rf == null) {
                continue;
            }
            if (!filesQuery.isEmpty()
                    && (rf.szFileName == null
                    || !rf.szFileName.toLowerCase(Locale.ROOT).contains(filesQuery))) {
                continue;
            }
            any = true;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackgroundResource(R.drawable.bg_list_item);
            TextView icon = new TextView(this);
            icon.setText("\uD83D\uDCC4");
            icon.setTextSize(18);
            icon.setLayoutParams(new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(icon);
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView name = new TextView(this);
            name.setText(rf.szFileName);
            name.setTextColor(0xFFE0E0E0);
            name.setTextSize(14);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(name);
            TextView sub = new TextView(this);
            sub.setText(formatBytes(rf.nFileSize)
                    + (TextUtils.isEmpty(rf.szUsername) ? "" : "  \u2022  " + rf.szUsername));
            sub.setTextColor(0xFF888888);
            sub.setTextSize(11);
            mid.addView(sub);
            row.addView(mid);
            row.setOnClickListener(v -> downloadRemoteFile(rf));
            row.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle(rf.szFileName)
                        .setItems(new String[]{"Download", "Delete from server"}, (d, which) -> {
                            if (which == 0) {
                                downloadRemoteFile(rf);
                            } else {
                                confirmDeleteRemoteFile(rf);
                            }
                        })
                        .show();
                return true;
            });
            filesList.addView(row);
        }
        if (!any) {
            TextView empty = new TextView(this);
            empty.setText(filesQuery.isEmpty()
                    ? "No files in this channel yet.\nTap Upload to send one."
                    : "No files match your search.");
            empty.setTextColor(0xFF888888);
            empty.setTextSize(13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24), dp(30), dp(24), dp(30));
            filesList.addView(empty);
        }
    }

    private void confirmDeleteRemoteFile(final RemoteFile rf) {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + rf.szFileName + "?")
                .setMessage("This removes the file for everyone in the channel.")
                .setPositiveButton("Delete", (d, w) -> {
                    try {
                        if (ttclient != null) {
                            ttclient.doDeleteFile(myChannelId, rf.nFileID);
                        }
                    } catch (Throwable t) {
                        Toast.makeText(this, "Delete failed", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void downloadRemoteFile(RemoteFile rf) {
        if (ttclient == null || myChannelId <= 0) {
            return;
        }
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) {
                dir = getFilesDir();
            }
            if (!dir.exists()) {
                dir.mkdirs();
            }
            String safe = rf.szFileName == null ? "file" : rf.szFileName;
            File out = new File(dir, safe);
            int cmdid = ttclient.doRecvFile(myChannelId, rf.nFileID, out.getAbsolutePath());
            if (cmdid <= 0) {
                Toast.makeText(this, "Download could not start", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Downloading " + safe, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Download failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void pickUploadFile() {
        if (ttclient == null || !loggedIn || myChannelId <= 0) {
            Toast.makeText(this, "Join a channel first.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_UPLOAD);
        } catch (Throwable t) {
            Toast.makeText(this, "File picker failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    name = c.getString(idx);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (TextUtils.isEmpty(name)) {
            name = uri.getLastPathSegment();
        }
        if (TextUtils.isEmpty(name)) {
            name = "file";
        }
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.replace('\\', '_').replace('/', '_');
    }

    private String copyUriToCache(Uri uri, String subdir, String name) throws Exception {
        File dir = new File(getCacheDir(), subdir);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        File out = new File(dir, name);
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new Exception("Cannot open file");
        }
        FileOutputStream fos = new FileOutputStream(out);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
        } finally {
            try {
                fos.close();
            } catch (Throwable ignored) {
            }
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
        return out.getAbsolutePath();
    }

    private void uploadPickedFile(Uri uri) {
        if (ttclient == null || myChannelId <= 0) {
            return;
        }
        try {
            String name = queryDisplayName(uri);
            String path = copyUriToCache(uri, "upload", name);
            int cmdid = ttclient.doSendFile(myChannelId, path);
            if (cmdid <= 0) {
                Toast.makeText(this, "Upload could not start", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Uploading " + name, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Upload failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onCmdFileNew(RemoteFile remfile) {
        if (remfile != null && remfile.nFileID > 0) {
            remoteFiles.put(remfile.nFileID, remfile);
            if (currentTab == 5) {
                rebuildFilesPage();
            }
        }
    }

    @Override
    public void onCmdFileRemove(RemoteFile remfile) {
        if (remfile != null) {
            remoteFiles.remove(remfile.nFileID);
            if (currentTab == 5) {
                rebuildFilesPage();
            }
        }
    }

    @Override
    public void onFileTransfer(FileTransfer ft) {
        if (ft == null) {
            return;
        }
        if (ft.nStatus == FileTransferStatus.FILETRANSFER_FINISHED
                || ft.nStatus == FileTransferStatus.FILETRANSFER_ERROR
                || ft.nStatus == FileTransferStatus.FILETRANSFER_CLOSED) {
            if (ft.nStatus == FileTransferStatus.FILETRANSFER_FINISHED) {
                appendChat(ft.bInbound
                        ? "[files] Downloaded " + ft.szRemoteFileName
                        : "[files] Uploaded " + ft.szRemoteFileName);
            }
            if (ft.nStatus != FileTransferStatus.FILETRANSFER_FINISHED) {
                fileTransfers.remove(ft.nTransferID);
            } else {
                fileTransfers.put(ft.nTransferID, ft);
            }
        } else {
            fileTransfers.put(ft.nTransferID, ft);
        }
        if (currentTab == 5) {
            rebuildFilesPage();
        }
    }

    // ---- Streaming tab (TeamTalk X style media file player) ----

    private void rebuildStreamPage() {
        if (streamBox == null) {
            return;
        }
        streamBox.removeAllViews();
        TextView file = new TextView(this);
        file.setText(streamActive ? "Playing: " + streamFileName
                : (streamPath == null ? "No media file selected." : "Selected: " + streamFileName));
        file.setTextColor(0xFFE0E0E0);
        file.setTextSize(14);
        file.setTypeface(null, Typeface.BOLD);
        file.setPadding(dp(4), dp(4), dp(4), dp(8));
        streamBox.addView(file);

        TextView choose = new TextView(this);
        choose.setText(streamActive ? "Change File" : "Choose File");
        choose.setTextColor(0xFFFFFFFF);
        choose.setTextSize(13);
        choose.setTypeface(null, Typeface.BOLD);
        choose.setGravity(Gravity.CENTER);
        choose.setBackgroundResource(R.drawable.bg_btn_accent);
        choose.setPadding(dp(12), dp(10), dp(12), dp(10));
        choose.setOnClickListener(v -> pickStreamFile());
        streamBox.addView(choose);

        if (!streamActive) {
            streamPosText = null;
            TextView hint = new TextView(this);
            hint.setText("Stream an audio or video file to your channel.\nOthers hear it and can see the video.");
            hint.setTextColor(0xFF888888);
            hint.setTextSize(12);
            hint.setPadding(dp(4), dp(16), dp(4), dp(4));
            streamBox.addView(hint);
            return;
        }

        streamPosText = new TextView(this);
        streamPosText.setText(formatStreamPosition(currentStreamPosMs()));
        streamPosText.setTextColor(0xFF00D4AA);
        streamPosText.setTextSize(22);
        streamPosText.setTypeface(null, Typeface.BOLD);
        streamPosText.setGravity(Gravity.CENTER);
        streamPosText.setPadding(dp(4), dp(18), dp(4), dp(12));
        streamBox.addView(streamPosText);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        streamBox.addView(controls);

        TextView back = new TextView(this);
        back.setText("-10s");
        styleStreamButton(back);
        back.setOnClickListener(v -> seekStream(-10000));
        controls.addView(back);

        TextView pause = new TextView(this);
        pause.setText(streamPaused ? "Resume" : "Pause");
        styleStreamButton(pause);
        pause.setOnClickListener(v -> toggleStreamPause());
        controls.addView(pause);

        TextView fwd = new TextView(this);
        fwd.setText("+10s");
        styleStreamButton(fwd);
        fwd.setOnClickListener(v -> seekStream(10000));
        controls.addView(fwd);

        TextView stop = new TextView(this);
        stop.setText("Stop");
        stop.setTextColor(0xFFFFFFFF);
        stop.setTextSize(13);
        stop.setTypeface(null, Typeface.BOLD);
        stop.setGravity(Gravity.CENTER);
        stop.setBackgroundResource(R.drawable.bg_btn_red);
        stop.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(14);
        slp.gravity = Gravity.CENTER_HORIZONTAL;
        stop.setLayoutParams(slp);
        stop.setOnClickListener(v -> stopMediaStream(true));
        streamBox.addView(stop);
    }

    private void styleStreamButton(TextView tv) {
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundResource(R.drawable.bg_btn_tertiary);
        tv.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        tv.setLayoutParams(lp);
    }

    private void pickStreamFile() {
        if (ttclient == null || !loggedIn || myChannelId <= 0) {
            Toast.makeText(this, "Join a channel first.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_STREAM);
        } catch (Throwable t) {
            Toast.makeText(this, "File picker failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private VideoCodec streamVideoCodec() {
        // Same VP8 defaults as the official TeamTalk Android app: 256 kbit/s, realtime.
        return new VideoCodec(true);
    }

    private void startMediaStream(Uri uri) {
        if (ttclient == null || myChannelId <= 0) {
            return;
        }
        try {
            if (streamActive) {
                stopMediaStream(false);
            }
            String name = queryDisplayName(uri);
            String path = copyUriToCache(uri, "stream", name);
            MediaFilePlayback mpb = new MediaFilePlayback();
            mpb.bPaused = false;
            mpb.uOffsetMSec = 0;
            boolean ok = ttclient.startStreamingMediaFileToChannel(
                    path, mpb, streamVideoCodec());
            if (!ok) {
                Toast.makeText(this, "Could not play this file.", Toast.LENGTH_LONG).show();
                return;
            }
            streamPath = path;
            streamFileName = name;
            streamActive = true;
            streamPaused = false;
            streamStartPosMs = 0;
            streamBaseWallMs = SystemClock.elapsedRealtime();
            appendChat("[stream] Streaming " + name);
            handler.removeCallbacks(streamTick);
            handler.post(streamTick);
            rebuildStreamPage();
            rebuildMediaPage();
        } catch (Throwable t) {
            Toast.makeText(this, "Stream failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private long currentStreamPosMs() {
        if (!streamActive) {
            return 0;
        }
        if (streamPaused) {
            return streamStartPosMs;
        }
        return streamStartPosMs + Math.max(0, SystemClock.elapsedRealtime() - streamBaseWallMs);
    }

    private static String formatStreamPosition(long ms) {
        long sec = Math.max(0, ms / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private void toggleStreamPause() {
        if (!streamActive || ttclient == null) {
            return;
        }
        long pos = currentStreamPosMs();
        streamStartPosMs = pos;
        streamBaseWallMs = SystemClock.elapsedRealtime();
        streamPaused = !streamPaused;
        MediaFilePlayback mpb = new MediaFilePlayback();
        mpb.bPaused = streamPaused;
        mpb.uOffsetMSec = MediaFilePlaybackConstants.TT_MEDIAPLAYBACK_OFFSET_IGNORE;
        try {
            ttclient.updateStreamingMediaFileToChannel(mpb, streamVideoCodec());
        } catch (Throwable ignored) {
        }
        rebuildStreamPage();
    }

    private void seekStream(long deltaMs) {
        if (!streamActive || ttclient == null) {
            return;
        }
        long target = Math.max(0, currentStreamPosMs() + deltaMs);
        streamStartPosMs = target;
        streamBaseWallMs = SystemClock.elapsedRealtime();
        MediaFilePlayback mpb = new MediaFilePlayback();
        mpb.bPaused = streamPaused;
        mpb.uOffsetMSec = (int) Math.min(Integer.MAX_VALUE, target);
        try {
            ttclient.updateStreamingMediaFileToChannel(mpb, streamVideoCodec());
        } catch (Throwable ignored) {
        }
        if (streamPosText != null) {
            streamPosText.setText(formatStreamPosition(target));
        }
    }

    private void stopMediaStream(boolean updateUi) {
        boolean was = streamActive;
        streamActive = false;
        streamPaused = false;
        handler.removeCallbacks(streamTick);
        if (ttclient != null && was) {
            try {
                ttclient.stopStreamingMediaFileToChannel();
            } catch (Throwable ignored) {
            }
        }
        streamStartPosMs = 0;
        if (was && updateUi) {
            appendChat("[stream] Streaming stopped");
            rebuildStreamPage();
            rebuildMediaPage();
        }
    }

    // ---- TeamTalk event callbacks (called on the main thread by pollEvents) ----

    @Override
    public void onConnectSuccess() {
        connecting = false;
        setStatus("Connected. Logging in...");
        String nick = settings.displayName != null ? settings.displayName.trim() : "";
        if (TextUtils.isEmpty(nick)) {
            nick = !TextUtils.isEmpty(nickname) ? nickname : "ColliderTalk";
        }
        int cmdid = ttclient.doLoginEx(nick, username, password, "ColliderTalk");
        if (cmdid < 0) {
            setStatus("Login could not start");
            ensureReconnect();
        } else {
            CallService.start(this, serverLabel);
        }
    }

    @Override
    public void onConnectFailed() {
        connecting = false;
        setStatus("Connect failed");
        appendChat("[error] Connect failed");
        ensureReconnect();
    }

    @Override
    public void onConnectionLost() {
        stopCamera();
        stopScreenShare();
        stopMediaStream(true);
        stopVoice();
        closeAudio();
        connecting = false;
        loggedIn = false;
        myChannelId = 0;
        handRaised = false;
        raisedHands.clear();
        userAccounts.clear();
        bannedUsers.clear();
        if (accountsDialog != null) {
            try {
                accountsDialog.dismiss();
            } catch (Throwable ignored) {
            }
            accountsDialog = null;
        }
        if (bansDialog != null) {
            try {
                bansDialog.dismiss();
            } catch (Throwable ignored) {
            }
            bansDialog = null;
        }
        if (videoDialog != null) {
            try {
                videoDialog.dismiss();
            } catch (Throwable ignored) {
            }
        }
        stopWatchingUserVideo();
        stopLiveVideos();
        liveVideoIds.clear();
        liveVideoViews.clear();
        liveVideoBitmaps.clear();
        if (liveVideoBox != null) {
            liveVideoBox.removeAllViews();
        }
        if (liveVideoScroll != null) {
            liveVideoScroll.setVisibility(View.GONE);
        }
        updateCallButtons();
        users.clear();
        channels.clear();
        remoteFiles.clear();
        fileTransfers.clear();
        rebuildAll();
        appendChat("[error] Connection lost");
        playSound("connection_lost", "connection_lost");
        if (wantCall && !isFinishing()) {
            setStatus("Connection lost. Reconnecting...");
            ensureReconnect();
        }
    }

    @Override
    public void onCmdMyselfLoggedIn(int myUserId, UserAccount account) {
        loggedIn = true;
        connecting = false;
        handler.removeCallbacks(reconnectTick);
        if (account != null) {
            myUserType = account.uUserType;
            myUserRights = account.uUserRights;
        }
        CallService.update(this, serverLabel);
        initAudioDevices();
        applyOutputSettings();
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) {
        }
        appendChat("[status] Logged in");
        playSound("login", "login");
        speakEvent("Connected to server");
        try {
            List<String> paused = MonitorManager.get(this)
                    .pauseConflicts(host, tcpPort, username);
            if (!paused.isEmpty()) {
                String names = TextUtils.join(", ", paused);
                appendChat("[monitor] " + names + " paused while you are connected (same account).");
                Toast.makeText(this, "Monitor paused while connected: " + names
                        + " (same account).", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable ignored) {
        }
        try {
            ttclient.doChangeStatus(settings.statusMode,
                    settings.statusMessage == null ? "" : settings.statusMessage);
        } catch (Throwable ignored) {
        }
        sendProfilePicture(true);
        if (lastChannelId > 0 && channels.containsKey(lastChannelId)) {
            // Back in after a drop: go back to the channel the call was in.
            joinChannelById(lastChannelId);
        } else if (settings.autoJoinChannel) {
            joinConfiguredChannel();
        } else {
            setStatus("Logged in. Tap a channel to join.");
        }
        if (pendingPrivateOpen > 0) {
            int uid = pendingPrivateOpen;
            pendingPrivateOpen = 0;
            showTab(3);
            openPrivateChat(uid);
        } else if (currentTab == 7) {
            rebuildManagementPage();
        }
    }

    @Override
    public void onCmdMyselfLoggedOut() {
        loggedIn = false;
        connecting = false;
        wantCall = false;
        handler.removeCallbacks(reconnectTick);
        CallService.stop(this);
        try {
            MonitorManager.get(this).resumePaused();
        } catch (Throwable ignored) {
        }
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
        scheduleRebuild();
    }

    @Override
    public void onCmdUserLoggedOut(User user) {
        users.remove(user.nUserID);
        raisedHands.remove(user.nUserID);
        if (currentTab == 3) {
            if (privateChatOpen) {
                refreshPrivateChat();
            } else {
                refreshPrivateConversationList();
            }
        }
        scheduleRebuild();
    }

    @Override
    public void onCmdUserUpdate(User user) {
        users.put(user.nUserID, user);
        scheduleRebuild();
    }

    @Override
    public void onCmdUserJoinedChannel(User user) {
        users.put(user.nUserID, user);
        boolean me = user.nUserID == ttclient.getMyUserID();
        if (me) {
            myChannelId = user.nChannelID;
            lastChannelId = user.nChannelID;
            browseChannelId = user.nChannelID;
            setStatus("");
            handRaised = false;
            raisedHands.clear();
            updateCallButtons();
            initAudioDevices();
            applyOutputSettings();
            refreshRemoteFiles();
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
                if (handRaised) {
                    sendHandState(true);
                }
            }
        }
        applyUserMutes();
        scheduleRebuild();
    }

    @Override
    public void onCmdUserLeftChannel(int channelId, User user) {
        users.put(user.nUserID, user);
        if (user.nUserID == ttclient.getMyUserID()) {
            myChannelId = 0;
            lastChannelId = 0;
            handRaised = false;
            raisedHands.clear();
            updateCallButtons();
        } else if (channelId == myChannelId) {
            raisedHands.remove(user.nUserID);
            appendChat("[status] " + displayName(user) + " left the channel");
            playSound("leave_channel", "user_left");
            speakEvent(displayName(user) + " left the channel");
        }
        scheduleRebuild();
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
        int myId = ttclient != null ? ttclient.getMyUserID() : 0;
        boolean mine = msg.nFromUserID == myId;
        String name;
        if (mine) {
            name = "You";
        } else {
            User u = users.get(msg.nFromUserID);
            name = u != null ? displayName(u)
                    : (!TextUtils.isEmpty(msg.szFromUsername) ? msg.szFromUsername : "#" + msg.nFromUserID);
        }
        if (msg.nMsgType == TextMsgType.MSGTYPE_CUSTOM) {
            if (msg.szMessage.startsWith(HAND_PREFIX) && !mine) {
                boolean raised = msg.szMessage.endsWith("1");
                if (raised) {
                    raisedHands.add(msg.nFromUserID);
                } else {
                    raisedHands.remove(msg.nFromUserID);
                }
                scheduleRebuild();
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (msg.nMsgType == TextMsgType.MSGTYPE_USER) {
            int uid = mine ? msg.nToUserID : msg.nFromUserID;
            if (uid <= 0) {
                uid = msg.nFromUserID;
            }
            if (mine && isRecentOwnPrivateLine(uid, msg.szMessage, now)) {
                return;
            }
            addPrivateLine(uid, new ChatLine(LINE_PRIVATE, mine, name, msg.szMessage, now,
                    msg.nFromUserID));
            if (!mine) {
                playSound("private_message", "private_message");
                speakEvent("Private message from " + name);
                boolean viewing = activityResumed && currentTab == 3 && privateChatOpen
                        && privateTargetId == msg.nFromUserID;
                if (!viewing) {
                    notifyDirectMessage(msg.nFromUserID, name, msg.szMessage);
                }
            }
        } else if (msg.nMsgType == TextMsgType.MSGTYPE_BROADCAST) {
            addGlobalLine(new ChatLine(LINE_BROADCAST, mine, name, msg.szMessage, now,
                    msg.nFromUserID));
            if (!mine) {
                playSound("channel_message", "channel_message");
            }
        } else {
            addChannelLine(new ChatLine(LINE_CHANNEL, mine, name, msg.szMessage, now,
                    msg.nFromUserID));
            if (!mine) {
                playSound("channel_message", "channel_message");
            }
        }
    }

    @Override
    public void onCmdUserAccount(UserAccount useraccount) {
        if (useraccount == null || useraccount.szUsername == null) {
            return;
        }
        boolean found = false;
        for (int i = 0; i < userAccounts.size(); i++) {
            if (nullToEmpty(userAccounts.get(i).szUsername)
                    .equalsIgnoreCase(useraccount.szUsername)) {
                userAccounts.set(i, useraccount);
                found = true;
                break;
            }
        }
        if (!found) {
            userAccounts.add(useraccount);
        }
        refreshAccountsDialog();
    }

    @Override
    public void onCmdBannedUser(BannedUser banneduser) {
        if (banneduser == null) {
            return;
        }
        boolean found = false;
        for (BannedUser b : bannedUsers) {
            if (sameBan(b, banneduser)) {
                found = true;
                break;
            }
        }
        if (!found) {
            bannedUsers.add(banneduser);
        }
        refreshBansDialog();
    }

    @Override
    public void onCmdSuccess(int cmdId) {
        if (pendingAccountDeleteCmdId > 0 && cmdId == pendingAccountDeleteCmdId) {
            pendingAccountDeleteCmdId = 0;
            UserAccount acc = pendingAccountAfterDelete;
            pendingAccountAfterDelete = null;
            if (acc == null || ttclient == null) {
                return;
            }
            int id = 0;
            try {
                id = ttclient.doNewUserAccount(acc);
            } catch (Throwable ignored) {
            }
            if (id > 0) {
                for (int i = userAccounts.size() - 1; i >= 0; i--) {
                    if (nullToEmpty(userAccounts.get(i).szUsername)
                            .equalsIgnoreCase(nullToEmpty(acc.szUsername))) {
                        userAccounts.remove(i);
                    }
                }
                userAccounts.add(acc);
                refreshAccountsDialog();
                appendChat("[management] Updated user account " + acc.szUsername);
                Toast.makeText(this, "User account updated", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Could not update the user account",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onCmdChannelNew(Channel channel) {
        channels.put(channel.nChannelID, channel);
        scheduleRebuild();
    }

    @Override
    public void onCmdChannelUpdate(Channel channel) {
        channels.put(channel.nChannelID, channel);
        scheduleRebuild();
    }

    @Override
    public void onCmdChannelRemove(Channel channel) {
        channels.remove(channel.nChannelID);
        if (browseChannelId == channel.nChannelID) {
            browseChannelId = channel.nParentID;
        }
        scheduleRebuild();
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
    public void onUserVideoCapture(int nUserID, int nStreamID) {
        if (videoDialog != null && nUserID == videoTargetId) {
            pumpUserVideo();
        }
    }

    @Override
    public void onUserStateChange(User user) {
        users.put(user.nUserID, user);
        if (!users.containsKey(user.nUserID)) {
            return;
        }
        scheduleRebuild();
    }
}
