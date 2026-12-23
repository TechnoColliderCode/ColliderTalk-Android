package com.parekoy.bot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Per-session state for DJ mode. */
final class DjSession {
    private boolean active;
    private long generation;
    private int slotStart = -1;
    private int playedInSet, totalCompleted;
    private final Set<String> videoIds = new HashSet<>();
    private final Set<String> songKeys = new HashSet<>();
    private final List<Integer> breakOrder = new ArrayList<>();
    private int breakCursor;
    private int topicIndex=-1, topicPartCursor;
    private boolean introUsed, introPlaybackComplete, signoffUsed;
    private Track stagedFirstTrack;
    private DjSchedule.Slot slot;
    private final Random random = new Random();

    synchronized long start(int hour) { active=true; generation++; slotStart=-1; playedInSet=0; totalCompleted=0; videoIds.clear(); songKeys.clear(); introUsed=false; introPlaybackComplete=false; stagedFirstTrack=null; signoffUsed=false; slot=null; changeSlot(hour); return generation; }
    synchronized void stop() { active=false; generation++; }
    synchronized boolean active() { return active; }
    synchronized long advanceSlotGeneration() { return ++generation; }
    synchronized long switchSlot(int hour) { if(changeSlot(hour)) return ++generation; return generation; }
    synchronized long generation() { return generation; }
    synchronized DjSchedule.Slot slot() { return slot; }
    synchronized boolean changeSlot(int hour) {
        if (!active) return false;
        DjSchedule.Slot next=DjSchedule.forHour(hour);
        if (slotStart==next.startHour) return false;
        slot=next; slotStart=next.startHour; playedInSet=0; introUsed=false; introPlaybackComplete=false; stagedFirstTrack=null; signoffUsed=false; topicIndex=-1; topicPartCursor=0; makeBreakOrder(); return true;
    }
    private void makeBreakOrder() { breakOrder.clear(); for(int i=0;slot!=null && i<slot.breakLines.size();i++) breakOrder.add(i); Collections.shuffle(breakOrder,random); breakCursor=0; }
    synchronized boolean reserve(YouTube.MixEntry e) {
        if(!active || e==null || e.id==null || !e.id.matches("[\\w-]{11}") || videoIds.contains(e.id)) return false;
        if(SongKey.matches(e.title,e.channel,songKeys)) return false;
        videoIds.add(e.id); songKeys.addAll(SongKey.keys(e.title,e.channel)); return true;
    }
    /** 1.9.32: true when this track already played in this set. Unlike reserve(), it changes nothing. */
    synchronized boolean played(YouTube.MixEntry e) {
        if(e==null || e.id==null) return false;
        return videoIds.contains(e.id) || SongKey.matches(e.title,e.channel,songKeys);
    }

    synchronized boolean shouldBreak() { return active && playedInSet>0 && playedInSet%5==0; }
    synchronized void completedSong() { if(active) { playedInSet++; totalCompleted++; } }
    synchronized int totalCompleted() { return totalCompleted; }
    synchronized int topicIndex() { return topicIndex; }
    synchronized int nextTopicIndex(int count) { if(count<=0) return -1; if(topicIndex<0) topicIndex=random.nextInt(count); return topicIndex; }
    synchronized void chooseTopic(int count) { topicIndex=count<=0?-1:random.nextInt(count); topicPartCursor=0; }
    synchronized void selectTopic(int index) { topicIndex=index; topicPartCursor=0; }
    synchronized void setTopicIndex(int value) { topicIndex=value; topicPartCursor=0; }
    synchronized void resetTopicPart() { topicPartCursor=0; }
    synchronized int nextTopicPart() { return topicPartCursor++; }
    synchronized int topicPartsPlayed() { return topicPartCursor; }
    synchronized int pickTopic(int topicCount) { if(topicIndex<0 && topicCount>0) topicIndex=random.nextInt(topicCount); return topicIndex; }
    synchronized boolean introNeeded() { return active && !introUsed; }
    synchronized boolean signoffNeeded() { return active && !signoffUsed; }
    synchronized void markIntro() { introUsed=true; }
    synchronized void stageFirstTrack(Track track) { if(stagedFirstTrack==null) stagedFirstTrack=track; }
    synchronized boolean introComplete() { return introPlaybackComplete; }
    synchronized void introPlaybackComplete() { introPlaybackComplete=true; }
    synchronized Track takeFirstTrackIfReady() { if(!introPlaybackComplete || stagedFirstTrack==null) return null; Track t=stagedFirstTrack; stagedFirstTrack=null; return t; }
    synchronized void markSignoff() { signoffUsed=true; }
    synchronized int nextBreakIndex() {
        if(slot==null || slot.breakLines.isEmpty()) return -1;
        if(breakCursor>=breakOrder.size()) makeBreakOrder();
        return breakOrder.get(breakCursor++);
    }
    synchronized int playedInSet() { return playedInSet; }
    synchronized int playedTrackCount() { return videoIds.size(); }
}
