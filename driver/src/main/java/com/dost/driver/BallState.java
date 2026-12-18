package com.dost.driver;

/**
 * Canonical ball-state vocabulary, aligned in full with the
 * reference state table (grok-icon-study replica/src/tables.js:
 * GROUPS / EYE_PLAYLIST / EYE_HOLD_MS / BLINK_MS) — same state
 * names, same groups, same expression pools, hold and blink
 * cadences. The vocabulary is complete even though Dost's own
 * conditions currently drive only a few states; which condition
 * triggers which state is Dost's call-site mapping (see
 * FloatingUi.ballState), kept separate from this table so
 * internal condition names never enter the state vocabulary.
 *
 * <p>Groups: Lifecycle (sleeping, waking, idle, listening, thinking, searching, working); Reactions (excited, surprised, suspicious, angry, drowsy, happy, curious, confused, bored, proud, shy, sad, laughing, scared, playful, celebrate); Agent morphs (orbit, radar, progress); Product lifecycle (spawning, humming, loading, dictating, writing, sending, receiving, uploading, notifying, alerting, dragging, bouncing, powering-down).
 *
 * <p>{@code default} is not a state: it is only the fallback
 * slot for agent-uploaded icon art. Icon states are default
 * plus every canonical state. The old Muse avatar-art names
 * making/milestone are deleted, with no aliases.
 */
final class BallState {
    private BallState() {}

    static final int SLEEPING = 0;
    static final int WAKING = 1;
    static final int IDLE = 2;
    static final int LISTENING = 3;
    static final int THINKING = 4;
    static final int SEARCHING = 5;
    static final int WORKING = 6;
    static final int EXCITED = 7;
    static final int SURPRISED = 8;
    static final int SUSPICIOUS = 9;
    static final int ANGRY = 10;
    static final int DROWSY = 11;
    static final int HAPPY = 12;
    static final int CURIOUS = 13;
    static final int CONFUSED = 14;
    static final int BORED = 15;
    static final int PROUD = 16;
    static final int SHY = 17;
    static final int SAD = 18;
    static final int LAUGHING = 19;
    static final int SCARED = 20;
    static final int PLAYFUL = 21;
    static final int CELEBRATE = 22;
    static final int ORBIT = 23;
    static final int RADAR = 24;
    static final int PROGRESS = 25;
    static final int SPAWNING = 26;
    static final int HUMMING = 27;
    static final int LOADING = 28;
    static final int DICTATING = 29;
    static final int WRITING = 30;
    static final int SENDING = 31;
    static final int RECEIVING = 32;
    static final int UPLOADING = 33;
    static final int NOTIFYING = 34;
    static final int ALERTING = 35;
    static final int DRAGGING = 36;
    static final int BOUNCING = 37;
    static final int POWERING_DOWN = 38;

    /** Group labels, in table order. */
    static final String[] GROUP_LABELS = {"Lifecycle", "Reactions", "Agent morphs", "Product lifecycle"};

    /** Canonical state names grouped as in the reference table. */
    static final String[][] GROUPS = {
        {"sleeping", "waking", "idle", "listening", "thinking", "searching", "working"},
        {"excited", "surprised", "suspicious", "angry", "drowsy", "happy", "curious", "confused", "bored", "proud", "shy", "sad", "laughing", "scared", "playful", "celebrate"},
        {"orbit", "radar", "progress"},
        {"spawning", "humming", "loading", "dictating", "writing", "sending", "receiving", "uploading", "notifying", "alerting", "dragging", "bouncing", "powering-down"},
    };

    /** All canonical state names, flattened in group order. */
    static final String[] NAMES = {
        "sleeping", "waking", "idle", "listening", "thinking", "searching",
        "working", "excited", "surprised", "suspicious", "angry", "drowsy",
        "happy", "curious", "confused", "bored", "proud", "shy",
        "sad", "laughing", "scared", "playful", "celebrate", "orbit",
        "radar", "progress", "spawning", "humming", "loading", "dictating",
        "writing", "sending", "receiving", "uploading", "notifying", "alerting",
        "dragging", "bouncing", "powering-down",
    };

    /** Icon states: fallback slot plus every canonical state. */
    static final String[] ICON_STATES = {
        "default", "sleeping", "waking", "idle", "listening", "thinking",
        "searching", "working", "excited", "surprised", "suspicious", "angry",
        "drowsy", "happy", "curious", "confused", "bored", "proud",
        "shy", "sad", "laughing", "scared", "playful", "celebrate",
        "orbit", "radar", "progress", "spawning", "humming", "loading",
        "dictating", "writing", "sending", "receiving", "uploading", "notifying",
        "alerting", "dragging", "bouncing", "powering-down",
    };

    /** Expression playlist per state, indexed by state id. */
    static final int[][] EYE_PLAYLIST = {
        {13, 22, 4}, // sleeping
        {13}, // waking
        {0, 8}, // idle
        {10, 1, 19}, // listening
        {8, 16, 14, 17, 5}, // thinking
        {15, 9, 3, 20, 12, 18}, // searching
        {7, 16, 11, 10}, // working
        {2, 17, 21, 3, 11}, // excited
        {3, 21}, // surprised
        {14, 5, 23}, // suspicious
        {7, 16}, // angry
        {4, 22, 13}, // drowsy
        {2, 11, 17, 19}, // happy
        {3, 21, 0, 15}, // curious
        {14, 5, 8}, // confused
        {4, 22, 0}, // bored
        {15, 8, 2}, // proud
        {0, 24, 13}, // shy
        {4, 13, 22}, // sad
        {2, 11, 17}, // laughing
        {3, 21}, // scared
        {2, 17, 11, 8}, // playful
        {2, 8, 17}, // celebrate
        {0, 8}, // orbit
        {0, 8}, // radar
        {0, 8}, // progress
        {3, 0}, // spawning
        {0, 8}, // humming
        {0, 8}, // loading
        {10, 1, 19}, // dictating
        {15, 9}, // writing
        {0, 8}, // sending
        {19, 0, 8}, // receiving
        {15, 9, 8}, // uploading
        {3, 21, 0}, // notifying
        {3, 21}, // alerting
        {3, 15, 0}, // dragging
        {2, 17}, // bouncing
        {13, 22}, // powering-down
    };

    /** Expression hold range {minMs, maxMs} per state. */
    static final long[][] EYE_HOLD_MS = {
        {6000, 10000}, // sleeping
        {800, 800}, // waking
        {9000, 16000}, // idle
        {2800, 5000}, // listening
        {2000, 3600}, // thinking
        {1000, 1800}, // searching
        {1800, 3200}, // working
        {1100, 2000}, // excited
        {2500, 4000}, // surprised
        {2600, 4500}, // suspicious
        {2200, 3800}, // angry
        {4000, 8000}, // drowsy
        {2500, 4500}, // happy
        {1800, 3200}, // curious
        {2200, 3800}, // confused
        {3500, 6000}, // bored
        {3500, 6000}, // proud
        {3000, 5500}, // shy
        {4000, 7000}, // sad
        {1200, 2400}, // laughing
        {900, 1800}, // scared
        {1500, 3000}, // playful
        {1400, 2600}, // celebrate
        {4000, 8000}, // orbit
        {4000, 8000}, // radar
        {4000, 8000}, // progress
        {1200, 1200}, // spawning
        {5000, 9000}, // humming
        {6000, 10000}, // loading
        {4000, 8000}, // dictating
        {4000, 8000}, // writing
        {4000, 8000}, // sending
        {4000, 8000}, // receiving
        {4000, 8000}, // uploading
        {1500, 2600}, // notifying
        {2000, 3600}, // alerting
        {1600, 3000}, // dragging
        {3000, 6000}, // bouncing
        {6000, 9000}, // powering-down
    };

    /** Blink interval range {minMs, maxMs} per state; {0, 0} = no blink. */
    static final long[][] BLINK_MS = {
        {0, 0}, // sleeping
        {0, 0}, // waking
        {6000, 14000}, // idle
        {3000, 7000}, // listening
        {3500, 7000}, // thinking
        {1600, 4000}, // searching
        {2800, 5500}, // working
        {2000, 4000}, // excited
        {1800, 3500}, // surprised
        {4500, 8000}, // suspicious
        {3500, 7000}, // angry
        {0, 0}, // drowsy
        {2500, 5000}, // happy
        {2500, 5500}, // curious
        {2800, 5500}, // confused
        {4000, 8000}, // bored
        {3500, 7000}, // proud
        {3000, 6000}, // shy
        {4000, 8000}, // sad
        {2500, 5000}, // laughing
        {1200, 3000}, // scared
        {2000, 4500}, // playful
        {2200, 4500}, // celebrate
        {0, 0}, // orbit
        {0, 0}, // radar
        {0, 0}, // progress
        {0, 0}, // spawning
        {4000, 8000}, // humming
        {0, 0}, // loading
        {0, 0}, // dictating
        {0, 0}, // writing
        {0, 0}, // sending
        {0, 0}, // receiving
        {0, 0}, // uploading
        {2000, 4000}, // notifying
        {0, 0}, // alerting
        {2200, 4500}, // dragging
        {0, 0}, // bouncing
        {0, 0}, // powering-down
    };

    static String name(int stateId) {
        return NAMES[stateId];
    }

    static boolean isIconState(String state) {
        for (String s : ICON_STATES) if (s.equals(state)) return true;
        return false;
    }
}
