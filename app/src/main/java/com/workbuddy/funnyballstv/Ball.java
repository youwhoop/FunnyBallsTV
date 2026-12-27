package com.workbuddy.funnyballstv;

/** One funny ball: logical color + purely visual animation state. */
public class Ball {
    public static final int WILD = 99;

    public static final int MOOD_SLEEP = 0;
    public static final int MOOD_AWAKE = 1;
    public static final int MOOD_PAIN = 2;
    public static final int MOOD_HAPPY = 3;

    public final long id;
    public int color;

    // Smooth sliding from the previous cell to the current cell.
    public int fromRow;
    public int fromCol;
    public long animStart;
    public long animDuration = 220L;

    public int mood = MOOD_SLEEP;
    public long moodUntil = 0L;
    public String speech;
    public long speechUntil = 0L;
    public long blinkAt = 0L;
    public float pop = 1f;
    public final long bornAt;

    public Ball(long id, int color, int row, int col, long now) {
        this.id = id;
        this.color = color;
        this.bornAt = now;
        this.fromRow = row;
        this.fromCol = col;
        this.animStart = now - animDuration;
    }

    public void setMood(int mood, long now, long durationMs) {
        this.mood = mood;
        this.moodUntil = now + durationMs;
    }

    public void say(String text, long now, long durationMs) {
        this.speech = text;
        this.speechUntil = now + durationMs;
    }

    public boolean hasSpeech(long now) {
        return speech != null && now < speechUntil;
    }
}
