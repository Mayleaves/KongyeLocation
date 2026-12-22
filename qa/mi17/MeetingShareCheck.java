package com.lody.virtual.client.stub;

/** Replay the relay lifecycle, not elapsed-time guesses. No device or grant needed. */
public final class MeetingShareCheck {
    private static int checks;

    private static void check(String events, boolean expected) {
        MeetingShareFlow flow = new MeetingShareFlow();
        for (char event : events.toCharArray()) {
            switch (event) {
                case 'R': flow.resumed(); break;
                case 'P': flow.paused(); break;
                case 'G': flow.granted(); break;
                case '|': flow.endTransaction(); break;
                default: throw new AssertionError(event);
            }
        }
        if (flow.takeSwitch() != expected || flow.takeSwitch()) throw new AssertionError(events);
        checks++;
    }

    public static void main(String[] args) {
        check("RPGR|", false);       // 18:32:28 display, service ready before finish/pause
        check("RPGRP|", true);       // 18:32:16 task, transient resume and pause
        check("RPGR|P", false);      // Home after normal display grant
        check("RPGRP|R", false);     // Already returned to relay
        check("RPGRP|RP", false);    // Another pause after returning
        check("RPRP|", false);       // Cancel, no grant
        check("RPG|", false);        // Missing lifecycle evidence
        check("RPGP|", false);
        check("RPG|RP", false);      // Different transaction
        check("RPGRP|GR|", false);   // Later display request
        check("RPGR|PGRP|", true);   // Later task request
        System.out.println("PASS: " + checks + " picker lifecycle and one-shot checks");
    }
}
