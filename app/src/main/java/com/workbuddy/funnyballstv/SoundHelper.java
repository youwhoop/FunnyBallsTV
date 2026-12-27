package com.workbuddy.funnyballstv;

import android.media.AudioManager;
import android.media.ToneGenerator;

/** Tiny dependency-free sound effects for TV remote feedback. */
public class SoundHelper {
    private ToneGenerator tone;
    public boolean enabled = true;

    public void release() {
        if (tone != null) {
            try { tone.release(); } catch (Exception ignored) {}
            tone = null;
        }
    }

    private void play(int type, int durationMs) {
        if (!enabled) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 45);
            tone.startTone(type, durationMs);
        } catch (Exception ignored) {
        }
    }

    public void click() {
        play(ToneGenerator.TONE_PROP_BEEP, 55);
    }

    public void select() {
        play(ToneGenerator.TONE_PROP_BEEP2, 70);
    }

    public void move() {
        play(ToneGenerator.TONE_PROP_PROMPT, 90);
    }

    public void clear(int count) {
        play(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 90);
        if (count >= 7) play(ToneGenerator.TONE_PROP_ACK, 140);
    }

    public void fail() {
        play(ToneGenerator.TONE_CDMA_LOW_PBX_L, 170);
    }

    public void gameOver() {
        play(ToneGenerator.TONE_PROP_NACK, 320);
    }
}
