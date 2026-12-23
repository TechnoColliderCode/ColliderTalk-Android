package com.parekoy.bot;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Device-local three-hour DJ schedule and per-slot music/voice cues. */
final class DjSchedule {
    static final class Slot {
        final String name, assetKey, showTitle, genre, query, voice, intro, signoff;
        final List<String> breakLines;
        final int startHour;
        Slot(int startHour, String name, String assetKey, String showTitle, String genre, String query, String voice, String intro, String signoff, String... breakLines) {
            this.startHour=startHour; this.name=name; this.assetKey=assetKey; this.showTitle=showTitle; this.genre=genre; this.query=query; this.voice=voice; this.intro=intro; this.signoff=signoff;
            this.breakLines=Collections.unmodifiableList(Arrays.asList(breakLines));
        }
        String searchQuery() { return query; }
    }
    private static final Slot[] SLOTS = {
        new Slot(0,"Glenn","glenn","Gabi ng Pagninilay","quiet late-night reflections","quiet late night acoustic OPM soft songs","male",
            "Ako si DJ Glenn, kasama ninyo sa Gabi ng Pagninilay hanggang alas tres ng madaling-araw.",
            "Ako si DJ Glenn, pansamantala na tayong magpapaalam. Salamat sa pakikinig sa Gabi ng Pagninilay. Ingat at magandang gabi.", "Dahan-dahan lang tayo ngayong gabi. Sana may kantang tumama sa puso mo.","Pahinga muna sa ingay ng araw. Tuloy ang tahimik nating tugtugan.","Isang kanta pa para sa mga gising pa at nag-iisip.","Kumusta ang gabi mo? Kasama mo ako rito.","Mga kantang banayad lang habang papalalim ang gabi."),
        new Slot(3,"Pastor Bong","bong","Awit ng Pag-asa","Tagalog and English gospel","Tagalog English gospel worship songs","male",
            "Ako si Pastor Bong, kasama ninyo sa Awit ng Pag-asa. Gospel sa Tagalog at English hanggang alas sais.",
            "Ako si Pastor Bong, magpapaalam na muna. Maraming salamat sa pakikinig sa Awit ng Pag-asa. Pagpalain kayo.", "Nawa'y magbigay-lakas sa iyo ang awiting ito.","Isang paalala ng pag-asa sa umagang papalapit.","Sama-sama tayong makinig at magnilay.","Salamat sa pakikinig. Narito pa ang isang awit ng pananampalataya.","Gospel sa Tagalog at English, para sa payapang umaga."),
        new Slot(6,"Mark","mark","Gising at Galaw","dance tracks","EDM dance music house club dance hits","male",
            "Ako si DJ Mark, at ito ang Gising at Galaw. Dance tracks lang hanggang alas nuwebe. Tara!",
            "Ako si DJ Mark, oras na para magpaalam. Salamat sa pakikisabay sa Gising at Galaw. Kita tayo ulit!", "Tuloy ang sayawan, huwag muna tayong tumigil.","Ready na ba? Isang dance track pa!","Dagdagan natin ang energy ngayong umaga.","Pahinga sandali, tapos balik sa sayaw.","Dance music lang sa oras ni DJ Mark!"),
        new Slot(9,"Rhea","rhea","Hip-Hop Hapon","hip-hop","hip hop rap OPM hip hop tracks","female",
            "Ako si DJ Rhea, kasama ninyo sa Hip-Hop Hapon. Hip-hop hanggang tanghali, tara sa beat!",
            "Ako si DJ Rhea, magpapaalam na muna. Salamat sa pakikinig sa Hip-Hop Hapon. Ingat kayo!", "Ayan ang beat. Tuloy lang sa groove.","Hip-hop muna tayo, isang track pa.","Salamat sa pakikinig. Keep that rhythm going.","Bagong tugtog, parehong good vibes.","Ito ang oras ng hip-hop kasama si DJ Rhea."),
        new Slot(12,"Ian","ian","Hapong Pahinga","varied mellow siesta music","mellow acoustic OPM easy listening siesta music","male",
            "Ako si DJ Ian, kasama ninyo sa Hapong Pahinga. Mellow na sari-saring tugtugan hanggang alas tres.",
            "Ako si DJ Ian, magpapaalam na muna. Salamat sa pakikinig sa Hapong Pahinga. Sana nakapagpahinga kayo.", "Dahan-dahan lang, puwede ring magpahinga.","Sana nakakatulong ang mga kantang ito sa iyong hapon.","Mellow muna tayo habang nagpapahinga.","Isang banayad na kanta pa para sa siesta.","Puwedeng pumikit muna, nandito lang ang tugtugan."),
        new Slot(15,"Troy","troy","Reggae at Budots Tambayan","Tagalog and English reggae and budots remixes","Tagalog English reggae budots remix hits","male",
            "Ako si DJ Troy, kasama ninyo sa Reggae at Budots Tambayan. Reggae at budots hanggang alas sais!",
            "Ako si DJ Troy, magpapaalam na muna. Salamat sa tambay sa Reggae at Budots Tambayan. Ingat kayo!", "I-relax lang, reggae muna tayo.","Budots naman para gumalaw-galaw!","Reggae at budots, halo-halo pero pang-good vibes.","Isang kanta pa para sa hapon mo.","Kasama mo si DJ Troy hanggang uwian."),
        new Slot(18,"Rica","rica","Biyahe Pauwi","driving songs for the ride home","driving songs OPM upbeat road trip songs","female",
            "Ako si DJ Rica, kasama ninyo sa Biyahe Pauwi. Mga kantang swak sa daan hanggang alas nuwebe.",
            "Ako si DJ Rica, magpapaalam na muna. Salamat sa pakikinig sa Biyahe Pauwi. Ingat lagi!", "Ingat sa biyahe pauwi. Samahan ka muna ng kantang ito.","Relax lang sa daan, tuloy ang tugtugan.","Sana magaan ang biyahe mo pauwi.","Isang kanta pa habang nasa daan.","Ingat lagi, kasama mo si DJ Rica."),
        new Slot(21,"Jethro","jethro","Chill Hanggang Hatinggabi","chill","chill OPM laid back mellow songs","male",
            "Ako si DJ Jethro, kasama ninyo sa Chill Hanggang Hatinggabi. Dahan-dahan lang tayo.",
            "Ako si DJ Jethro, oras na para magpaalam. Salamat sa Chill Hanggang Hatinggabi. Magandang gabi!", "Chill lang muna tayo.","Sana okay ang araw mo. Relax ka muna.","Tuloy ang chill sounds ngayong gabi.","Isang banayad na kanta pa.","Kasama mo ako habang nagpapahinga ka."),
    };
    private DjSchedule() { }
    static Slot forHour(int hour) {
        int h=Math.floorMod(hour,24), start=(h/3)*3;
        for (Slot s:SLOTS) if (s.startHour==start) return s;
        throw new AssertionError("No DJ slot for hour " + h);
    }
    static List<Slot> slots() { return Collections.unmodifiableList(Arrays.asList(SLOTS)); }
    static String searchForGenre(Slot slot) { return slot == null ? "" : slot.query; }

    /** 2.0: a second, broader search for a slot whose own query is running thin. One query per
     *  slot was not enough material: a thin slot filled its queue from a handful of results and
     *  then had nothing fresh left, which is how a set ended up five songs long. */
    static String altSearchQuery(Slot slot) {
        if (slot == null) return "";
        String g = slot.genre == null ? "" : slot.genre.toLowerCase(Locale.ROOT);
        if (g.contains("dance")) return "dance songs official audio lyrics";
        if (g.contains("hip-hop")) return "OPM rap songs official audio lyrics";
        if (g.contains("gospel")) return "Tagalog gospel worship songs official audio lyrics";
        if (g.contains("reggae")) return "reggae budots remix official audio lyrics";
        if (g.contains("driving")) return "OPM road trip upbeat songs official audio lyrics";
        if (g.contains("chill")) return "OPM chill mellow songs official audio lyrics";
        if (g.contains("mellow") || g.contains("siesta")) return "OPM acoustic mellow songs official audio lyrics";
        if (g.contains("quiet")) return "OPM acoustic soft love songs official audio lyrics";
        return slot.query + " songs";
    }
    static boolean matchesGenre(Slot slot, String title, String channel) {
        if(slot==null) return false;
        String t=((title==null?"":title)+" "+(channel==null?"":channel)).toLowerCase(Locale.ROOT);
        String g=slot.genre.toLowerCase(Locale.ROOT);
        if(g.contains("dance")) return danceEvidence(title,channel);
        if(g.contains("hip-hop")) return t.contains("hip-hop")||t.contains("hip hop")||t.contains("rap")||t.contains(" hip ")||t.contains("hiphop");
        if(g.contains("gospel")) return t.contains("gospel")||t.contains("worship")||t.contains("praise")||t.contains("christian")||t.contains("hillsong");
        if(g.contains("reggae")) return t.contains("reggae")||t.contains("budots");
        if(g.contains("chill")) return t.contains("chill")||t.contains("acoustic")||t.contains("lofi")||t.contains("lo-fi")||t.contains("mellow");
        if(g.contains("mellow")||g.contains("siesta")) return t.contains("mellow")||t.contains("acoustic")||t.contains("easy listening")||t.contains("siesta");
        if(g.contains("driving")) return t.contains("road trip")||t.contains("driving")||t.contains("upbeat")||t.contains("car music")||t.contains("byahe");
        if(g.contains("quiet")) return t.contains("acoustic")||t.contains("soft")||t.contains("quiet")||t.contains("mellow")||t.contains("ballad")||t.contains("love song");
        return false;
    }

    /** Candidate policy shared by every scheduled DJ slot. Duration is seconds. */
    static boolean candidateAllowed(Slot slot, YouTube.MixEntry e) {
        return safeCandidate(e) && matchesGenre(slot, e.title, e.channel);
    }

    /** 1.9.32: every check candidateAllowed makes EXCEPT the genre keyword. The slot's own search
     *  query already targets the genre, so these are still that genre's tracks; the keyword was
     *  only a second guess at the same thing, and it rejected most of a correct result list. */
    static boolean safeCandidate(YouTube.MixEntry e) {
        if (e==null || e.id==null || !e.id.matches("[\\w-]{11}") || e.duration<60 || e.duration>420) return false;
        String title=(e.title==null?"":e.title).toLowerCase(Locale.ROOT);
        String t=(title+" "+(e.channel==null?"":e.channel)).toLowerCase(Locale.ROOT);
        String[] longForm={"1 hour","1-hour","one hour","hour mix","nonstop","non-stop","compilation","playlist","full album","extended","live set","loop","continuous","longplay","long play","full concert","full show"};
        for(String marker:longForm) if(t.contains(marker)) return false;
        // 1.9.17 fix: "mix" was a plain substring, so it also matched "remix" and "mixtape" - the
        // very words the reggae/budots slot and the dance slot are made of. Every real candidate was
        // thrown away and those two slots stopped with "no fresh songs" instead of playing. A mix is
        // only a long-form upload when it is its own word.
        if(title.matches("(?s).*\\bmix(es)?\\b.*")) return false;
        // 1.9.17 fix: karaoke was filtered in 1.9.13 and dropped in 1.9.16; a karaoke backing track
        // is never what the show should play.
        if(t.contains("karaoke") || t.contains("minus one")) return false;
        if(t.contains("official music video") || t.contains("official video") || t.contains("music video") || t.contains(" mv ") || t.startsWith("mv ") || t.contains("musicvideo")) return false;
        if(t.contains("shorts") || t.contains("teaser") || t.contains("trailer") || t.contains("reaction") || t.contains("review") || t.contains("tutorial")) return false;
        // Prefer clean lyric/audio uploads. Avoid noisy or explicit versions when identifiable.
        if(t.contains("explicit") || t.contains("dirty version") || t.contains("uncensored") || t.contains("parental advisory")) return false;
        return true;
    }

    /** Conservative title gate for the special dance-only slot. Search-query match alone is not enough. */
    static boolean danceEvidence(String title, String channel) {
        String text=((title==null?"":title)+" "+(channel==null?"":channel)).toLowerCase(Locale.ROOT);
        // 1.9.22: "dance mix" and "club mix" were listed here but candidateAllowed throws away every
        // title with the word "mix" in it first, so those two could never let a song through. Only
        // evidence that can actually win is listed.
        String[] evidence={"edm","electronic dance","dance music","house music","deep house","techno","trance","electro house","club music","dance remix","dance track","dance hits"};
        for(String e:evidence) if(text.contains(e)) return true;
        return false;
    }
}
