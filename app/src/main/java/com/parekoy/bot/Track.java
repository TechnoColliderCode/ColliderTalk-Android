package com.parekoy.bot;

/** One song: what the user asked for, and what yt-dlp found. */
public class Track {
    public String query = "";
    public String title = "";
    /** 0.17: a YouTube Music search result: its "Artist - Song" stays the title after the lookup. */
    public boolean keepTitle;
    public String id = "";
    public volatile double duration = 0;
    public String webpageUrl = "";
    public String uploader = "";
    public String userAgent = "";
    public String streamUrl = "";
    public boolean live = false;
    /** Extra HTTP headers for ffmpeg, as "Key: value\r\n" lines. */
    public String headers = "";
    /** 0.26: cookies for the media link, from the imported cookies.txt, in ffmpeg's -cookies form. */
    public String cookies = "";
    /** 0.26: the song starts held, as if x had been pressed (s after x, like Python's mpv). */
    public volatile boolean startPaused;
    public String requestedBy = "";
    /** How long the lookup took, for the log. */
    public long lookupMs;
    /** When this link was looked up (YouTube links stop working after some hours). */
    public long resolvedAt = System.currentTimeMillis();

    // For a queued request: the song looked up ahead of time, while another one plays.
    Track resolved;
    boolean resolving;
    String prefetchError;
    /** 0.10: lookups ahead of time that failed in a row (the crossfade stops asking after two). */
    int prefetchFails;
    /** DJ mode: this playback belongs to a timed, session-unique set. */
    long djGameToken;
    /** Who asked, so they hear when it starts or fails (null: nobody). */
    ParekoyBot.Replier reply;
    /** Guess the Song: this playback belongs to a timed, session-unique round. */
    long guessGameToken;
    /** Picked by autoplay. */
    boolean auto;
    /** The video autoplay picked this from. */
    String seed = "";
    /** Times this request was handed to the player (a link that fails gets one fresh lookup). */
    int starts;
    /** Added with q (it moves on to the next song if it fails). */
    boolean viaQueue;
    /** The play waiting for this request's lookup ahead of time. */
    int waitSeq;
    /** For a looked-up song: the request it came from. */
    Track request;

    /** A looked-up link older than this is looked up again before it plays. */
    static final long FRESH_MS = 2L * 60 * 60 * 1000;

    /** rf: a radio station (live; restarted when the stream drops, like Python's live restart). */
    public boolean radio;
    /** The station's name; title becomes "song | station" when the station sends song titles. */
    public String station = "";
    /** What to tell the requester when it starts, instead of "Now Playing" (radio). */
    String announce;
    /** 1.0: "Now Playing" was already said for this request (p says it from the search, like Python). */
    boolean npSaid;
    /** 1.0: the video id that early "Now Playing" named. */
    String npId;
    /** il: a Bilibili.tv result (n moves to the next result). */
    public boolean bili;
    /** From a saved playlist (pl). */
    boolean fromPlaylist;
    /** A radio stream from a saved playlist: played as it is, without yt-dlp. */
    boolean directRadio;
    /** u/p with a link that isn't YouTube or Bilibili: a stream check first (radio, audio file),
     *  then yt-dlp for any other site. */
    boolean link;
    /** 1.3: look this up again for a fresh stream link (no cached one): retries and the watchdog */
    boolean fresh;
    /** Where it came from, as written in playlists: YouTube, Radio, Bilibili.tv. */
    public String source = "YouTube";
    /** 0.9: seconds to start at (a song resumed after a u link interrupted it, like Python). */
    public double startAt;
    /** 0.9: the TeamTalk user id of whoever queued it (q), for Python's private messages. */
    public int requestedUid;
    /** 0.18, Python "dedication": the ded message, sent when this song plays. */
    ParekoyBot.Dedication dedication;
    /** 0.18, Python "request_group": one of a 2-10 song request (later ones go after it). */
    boolean requestGroup;
    /** 1.2 b: played by going back; the song that was on goes to the front (n returns to it). */
    boolean backNav;
    /** 1.2 b: the song b put in front, taken back out if this one can't be played. */
    Track backFrom;
    /** 1.2 pn: put at the top of the queue; with shuffle on it still plays first. */
    boolean playNext;

    boolean isFresh() { return System.currentTimeMillis() - resolvedAt < FRESH_MS; }

    public static Track request(String query, String by) {
        Track t = new Track();
        t.query = query;
        t.title = query;
        t.requestedBy = by;
        return t;
    }
}
