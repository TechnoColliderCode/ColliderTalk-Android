package com.parekoy.android;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * 0.11: TeamTalk .tt files (More options, Import/Export).
 *
 * Import follows the Python 3.3 version's import_tt_file: every &lt;host&gt; in the file becomes a
 * saved server, and one that is already saved (same host, TCP port and username) is skipped.
 * Fields are read the way the TeamTalk client itself reads them (qtTeamTalk utilxml.cpp and the
 * TeamTalk Android app's Utils.java): address, tcpport, udpport, encrypted, auth/username,
 * auth/password, auth/nickname, auth/statusmsg, join/channel, join/password, clientsetup/nickname
 * and clientsetup/gender. Python's own spellings (hostaddr, host, a bare username...) also work.
 *
 * Export writes the TeamTalk client's own layout (generateTTFile in qtTeamTalk), with
 * &lt;teamtalk version="5.0"&gt;. Python exports all servers into one file; here you can also pick
 * one server, which is the kind of file the TeamTalk app makes and opens.
 */
public final class TtFile {
    private TtFile() { }

    /** What an import found: the new servers, and a note for each one that was skipped. */
    public static final class Result {
        public final List<ServerProfile> added = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();
        /** Set when the file couldn't be read at all. */
        public String error;
    }

    // ------------------------------------------------------------------ import

    /** Reads a .tt file. Servers already in {@code existing} (and repeats inside the file) are skipped. */
    public static Result read(byte[] data, List<ServerProfile> existing) {
        Result res = new Result();
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setExpandEntityReferences(false);
            // TeamTalk's own files start with <!DOCTYPE teamtalk>, so a DOCTYPE is fine, but
            // nothing outside the file is ever loaded.
            try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Throwable ignored) { }
            try { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Throwable ignored) { }
            try { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false); } catch (Throwable ignored) { }
            DocumentBuilder b = f.newDocumentBuilder();
            doc = b.parse(new ByteArrayInputStream(data));
        } catch (Throwable e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            res.error = "Can't parse the file as XML: " + m;   // Python's wording
            return res;
        }
        Element root = doc.getDocumentElement();
        List<Element> hosts = new ArrayList<>();
        if (root != null) {
            NodeList nl = root.getElementsByTagName("host");   // Python: root.findall('.//host')
            for (int i = 0; i < nl.getLength(); i++) {
                Element h = (Element) nl.item(i);
                // A <host> inside another <host> is Python's spelling of the address, not a server.
                if (h.getParentNode() instanceof Element && "host".equalsIgnoreCase(((Element) h.getParentNode()).getTagName())) continue;
                hosts.add(h);
            }
            if (hosts.isEmpty() && "host".equalsIgnoreCase(root.getTagName())) hosts.add(root);
        }
        if (hosts.isEmpty()) {
            res.error = "No <host> entry found in the file \u2014 it may not be a valid .tt file.";
            return res;
        }
        Set<String> keys = new HashSet<>();
        if (existing != null) for (ServerProfile p : existing) keys.add(key(p));
        for (int i = 0; i < hosts.size(); i++) {
            Element h = hosts.get(i);
            ServerProfile p = new ServerProfile();
            String host = text(h, "address", "hostaddr", "host");
            if (host.isEmpty()) { res.notes.add("Host entry #" + (i + 1) + ": no address/host, skipped."); continue; }
            p.host = host;
            p.name = text(h, "name", "servername", "server-name");
            if (p.name.isEmpty()) p.name = host;
            Integer tcp = port(text(h, "tcpport"), 10333);
            Integer udp = port(text(h, "udpport"), tcp == null ? 10333 : tcp);
            if (tcp == null || udp == null) {
                res.notes.add("'" + p.name + "' (" + host + ") \u2014 the port isn't a number from 1 to 65535, skipped.");
                continue;
            }
            p.tcpPort = tcp;
            p.udpPort = udp;
            String enc = text(h, "encrypted").toLowerCase(Locale.ROOT);
            p.encrypted = enc.equals("true") || enc.equals("1") || enc.equals("yes");
            p.username = raw(h, "auth/username", "username");
            p.password = raw(h, "auth/password", "password");
            // TeamTalk: auth/nickname, and clientsetup/nickname wins when both are there.
            String nick = text(h, "clientsetup/nickname", "auth/nickname", "nickname");
            if (nick.isEmpty()) nick = p.username.trim();          // Python: nickname or username
            p.nickname = nick.isEmpty() ? "Parekoy" : nick;
            p.status = raw(h, "auth/statusmsg");
            p.channel = text(h, "join/channel", "channel");
            p.channelPassword = raw(h, "join/password");
            switch (text(h, "clientsetup/gender")) {   // TeamTalk: 1 male, 2 female, 3 neutral
                case "1": p.gender = 0; break;
                case "2": p.gender = 256; break;
                default: p.gender = 4096; break;
            }
            String k = key(p);
            if (keys.contains(k)) {
                res.notes.add("'" + p.name + "' (" + p.host + ") \u2014 already exists, skipped (duplicate).");
                continue;
            }
            keys.add(k);
            res.added.add(p);
        }
        return res;
    }

    /** Python's duplicate check: same host, TCP port and username. */
    static String key(ServerProfile p) {
        return p.host.trim() + "\n" + p.tcpPort + "\n" + p.username;
    }

    private static Integer port(String s, int dflt) {
        if (s.isEmpty()) return dflt;
        try {
            int v = Integer.parseInt(s.trim());
            return v >= 1 && v <= 65535 ? v : null;
        } catch (NumberFormatException e) { return null; }
    }

    /** The first of the paths ("a" or "a/b", direct children only) that has text, trimmed. */
    private static String text(Element h, String... paths) {
        for (String p : paths) {
            String v = find(h, p);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    /** Like text() but not trimmed (passwords can start or end with a space). */
    private static String raw(Element h, String... paths) {
        for (String p : paths) {
            String v = find(h, p);
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }

    private static String find(Element h, String path) {
        Element e = h;
        for (String part : path.split("/")) {
            e = child(e, part);
            if (e == null) return null;
        }
        return e.getTextContent();
    }

    private static Element child(Element e, String tag) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && ((Element) n).getTagName().equalsIgnoreCase(tag)) return (Element) n;
        }
        return null;
    }

    // ------------------------------------------------------------------ export

    /** The servers as one .tt file, in the TeamTalk client's layout. */
    public static String write(List<ServerProfile> servers) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n");
        sb.append("<!DOCTYPE teamtalk>\n");
        sb.append("<teamtalk version=\"5.0\">\n");
        for (ServerProfile p : servers) {
            sb.append(" <host>\n");
            el(sb, 2, "name", p.title());
            el(sb, 2, "address", p.host.trim());
            el(sb, 2, "tcpport", String.valueOf(p.tcpPort));
            el(sb, 2, "udpport", String.valueOf(p.udpPort));
            el(sb, 2, "encrypted", p.encrypted ? "true" : "false");
            if (!p.username.isEmpty()) {          // TeamTalk writes <auth> only with a username
                sb.append("  <auth>\n");
                el(sb, 3, "username", p.username);
                el(sb, 3, "password", p.password);
                el(sb, 3, "nickname", p.nickname.trim());
                el(sb, 3, "statusmsg", p.status == null ? "" : p.status);
                sb.append("  </auth>\n");
            }
            String ch = p.channel == null ? "" : p.channel.trim();
            if (!ch.isEmpty()) {                  // empty: auto follow, so no channel to join
                sb.append("  <join>\n");
                el(sb, 3, "channel", ch);
                el(sb, 3, "password", p.channelPassword == null ? "" : p.channelPassword);
                el(sb, 3, "join-last-channel", "false");
                sb.append("  </join>\n");
            }
            sb.append("  <clientsetup>\n");
            if (!p.nickname.trim().isEmpty()) el(sb, 3, "nickname", p.nickname.trim());
            el(sb, 3, "gender", p.gender == 0 ? "1" : p.gender == 256 ? "2" : "3");
            sb.append("  </clientsetup>\n");
            sb.append(" </host>\n");
        }
        sb.append("</teamtalk>\n");
        return sb.toString();
    }

    private static void el(StringBuilder sb, int indent, String tag, String value) {
        for (int i = 0; i < indent; i++) sb.append(' ');
        sb.append('<').append(tag).append('>').append(esc(value)).append("</").append(tag).append(">\n");
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default:
                    // XML 1.0 can't hold most control characters; drop them.
                    if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') break;
                    b.append(c);
            }
        }
        return b.toString();
    }

    /** A file name for one server: its name with characters file systems refuse taken out. */
    public static String fileName(ServerProfile p) {
        String n = p.title().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (n.isEmpty() || n.matches("\\.+")) n = "server";
        if (n.length() > 80) n = n.substring(0, 80);
        return n + ".tt";
    }
}
