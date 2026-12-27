package com.workbuddy.funnyballstv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Canvas-rendered game screen optimized for 10-foot Android TV viewing. */
public class GameView extends View {

    private enum Phase { MENU, PLAYING, PAUSED, HELP, GAMEOVER, OTA }

    private static final String[] COLOR_NAMES = {"", "红", "橙", "黄", "绿", "蓝", "紫"};
    private static final int[] BALL_LIGHT = {
            0xFFFF6B7A, 0xFFFFA94D, 0xFFFFD43B, 0xFF51CF66, 0xFF4DABF7, 0xFFB197FC
    };
    private static final int[] BALL_DARK = {
            0xFFC92A2A, 0xFFD9480F, 0xFFE67700, 0xFF2B8A3E, 0xFF1864AB, 0xFF6741D9
    };
    private static final String[] WAKE_LINES = {"hello!", "嗨~", "看我干嘛", "嘿嘿", "Hi!", "别碰我~"};
    private static final String[] PAIN_LINES = {"拜拜", "完了", "给我记住", "oh no", "啊~~", "不～"};

    private final GameEngine engine = new GameEngine();
    private final SoundHelper sound = new SoundHelper();
    private final OtaUpdateManager ota;
    private volatile String otaStatus = "";
    private volatile int otaProgress = -1;
    private final Random random = new Random();
    private final SharedPreferences prefs;

    private Phase phase = Phase.MENU;
    private GameEngine.Difficulty difficulty = GameEngine.Difficulty.NORMAL;
    private int menuIndex = 0;
    private int overIndex = 0;
    private int cursorR = 7;
    private int cursorC = 7;
    private int selectedR = -1;
    private int selectedC = -1;
    private List<int[]> reachable = new ArrayList<>();
    private final List<Vanish> vanishing = new ArrayList<>();
    private final List<Particle> particles = new ArrayList<>();
    private final List<FloatText> floatTexts = new ArrayList<>();
    private final Set<Long> greeted = new java.util.HashSet<>();

    private String hint = "用方向键移动光标，OK 选中小球";
    private long hintUntil = 0;
    private String lastEvent = "准备开始新的一局";
    private int bestScore = 0;
    private boolean soundEnabled = true;

    private int w, h;
    private int boardX, boardY, boardSize, cell, panelX, panelW;
    private int topBarH = 100;
    private int bottomBarH = 68;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint panelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static class Vanish {
        final Ball ball;
        final int row, col;
        final long start;
        final String speech;
        Vanish(Ball ball, int row, int col, long start) {
            this.ball = ball;
            this.row = row;
            this.col = col;
            this.start = start;
            this.speech = PAIN_LINES[Math.abs((int) ball.id) % PAIN_LINES.length];
        }
    }

    private static class Particle {
        float x, y, vx, vy;
        int color;
        long start;
        int life;
        Particle(float x, float y, int color, long start) {
            this.x = x; this.y = y; this.color = color; this.start = start;
            double a = Math.random() * Math.PI * 2;
            float speed = 60 + (float) Math.random() * 150;
            this.vx = (float) (Math.cos(a) * speed);
            this.vy = (float) (Math.sin(a) * speed);
            this.life = 550 + (int) (Math.random() * 250);
        }
    }

    private static class FloatText {
        final String text;
        final float x, y;
        final long start;
        final int color;
        FloatText(String text, float x, float y, long start, int color) {
            this.text = text; this.x = x; this.y = y; this.start = start; this.color = color;
        }
    }

    public GameView(Context context, AttributeSet attrs) {
        super(context, attrs);
        prefs = context.getSharedPreferences("funnyballs_tv", Context.MODE_PRIVATE);
        bestScore = prefs.getInt("best_score", 0);
        soundEnabled = prefs.getBoolean("sound", true);
        sound.enabled = soundEnabled;
        String diff = prefs.getString("difficulty", GameEngine.Difficulty.NORMAL.name());
        try {
            difficulty = GameEngine.Difficulty.valueOf(diff);
        } catch (Exception ignored) {
            difficulty = GameEngine.Difficulty.NORMAL;
        }
        engine.newGame(difficulty);
        ota = new OtaUpdateManager(context);
        setFocusable(true);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        smallPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        // Silent background update check (at most once every 6 hours).
        if (!ota.getOtaUrl().isEmpty()
                && System.currentTimeMillis() - ota.lastCheckTime() > 6 * 3600 * 1000L) {
            ota.check(new OtaUpdateManager.CheckCallback() {
                @Override public void onUpdateFound(String version, String apkUrl) {
                    otaStatus = "发现新版本 v" + version;
                }
                @Override public void onUpToDate() {}
                @Override public void onError(String message) {}
            });
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = width;
        h = height;
        topBarH = Math.max(76, (int) (h * 0.095));
        bottomBarH = Math.max(52, (int) (h * 0.068));
        int margin = (int) (w * 0.038);
        int gap = (int) (w * 0.030);
        int availH = h - topBarH - bottomBarH;
        int maxBoardW = (int) ((w - 2 * margin - gap) * 0.68);
        boardSize = Math.min(availH - 2 * (int) (h * 0.024), maxBoardW);
        boardSize = Math.max(180, boardSize / GameEngine.SIZE * GameEngine.SIZE);
        cell = boardSize / GameEngine.SIZE;
        boardSize = cell * GameEngine.SIZE;
        boardX = margin;
        boardY = topBarH + (availH - boardSize) / 2;
        panelX = boardX + boardSize + gap;
        panelW = Math.max(160, w - panelX - margin);
    }

    // ------------------------------------------------------------------ loop

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.currentTimeMillis();
        drawBackground(canvas, now);
        drawTopBar(canvas, now);
        drawBoard(canvas, now);
        drawPanel(canvas, now);
        drawBottomBar(canvas, now);
        drawEffects(canvas, now);

        if (phase == Phase.MENU) drawMenu(canvas, now);
        else if (phase == Phase.HELP) drawHelp(canvas);
        else if (phase == Phase.PAUSED) drawOverlay(canvas, "已暂停", "按 OK 继续游戏", now);
        else if (phase == Phase.GAMEOVER) drawGameOver(canvas, now);
        else if (phase == Phase.OTA) drawOtaOverlay(canvas, now);

        prune(now);
        postInvalidateOnAnimation();
    }

    private void drawBackground(Canvas canvas, long now) {
        bgPaint.setShader(new LinearGradient(0, 0, 0, h, 0xFF0B1026, 0xFF1A2148, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, bgPaint);
        bgPaint.setShader(null);

        int glowX = (int) (w * 0.72);
        int glowY = (int) (h * 0.45);
        float glowR = Math.max(w, h) * 0.42f;
        bgPaint.setShader(new RadialGradient(glowX, glowY, glowR, 0x332C6BFF, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, bgPaint);
        bgPaint.setShader(null);

        // Subtle drifting sparkles
        bgPaint.setColor(0x40A5D8FF);
        for (int i = 0; i < 24; i++) {
            float sx = ((i * 197.3f + now * 0.004f * (1 + i % 3)) % w);
            float sy = ((i * 113.7f) % h);
            float rad = 1.5f + (i % 3);
            canvas.drawCircle(sx, sy, rad, bgPaint);
        }
    }

    private void drawTopBar(Canvas canvas, long now) {
        panelPaint.setColor(0x800E1636);
        roundRect(canvas, 20, 12, w - 40, topBarH - 20, 18, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x334DABF7);
        accentPaint.setStrokeWidth(2);
        roundRect(canvas, 20, 12, w - 40, topBarH - 20, 18, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        int cy = (topBarH - 8) / 2;
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(sp(30));
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("搞怪碰碰球", 48, cy + sp(9), textPaint);

        textPaint.setColor(0xFF74C0FC);
        textPaint.setTextSize(sp(15));
        canvas.drawText("ANDROID TV", 48 + textPaint.measureText("搞怪碰碰球") + 18, cy + sp(7), textPaint);

        // Score cards
        int cardW = sp(150);
        int startX = w / 2 - (int) (cardW * 1.5) - 30;
        drawStat(canvas, startX, 20, cardW, topBarH - 36, "得分", String.valueOf(engine.score), 0xFFFFD43B);
        drawStat(canvas, startX + cardW + 20, 20, cardW, topBarH - 36, "最高分", String.valueOf(Math.max(bestScore, engine.score)), 0xFF74C0FC);
        drawStat(canvas, startX + (cardW + 20) * 2, 20, cardW, topBarH - 36, "空格", String.valueOf(engine.emptyCount()), 0xFF69DB7C);

        // Difficulty badge
        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setTextSize(sp(20));
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText("难度：" + difficulty.label, w - 48, cy + sp(7), textPaint);
    }

    private void drawStat(Canvas canvas, int x, int y, int cw, int ch, String label, String value, int color) {
        panelPaint.setColor(0x601B264E);
        roundRect(canvas, x, y, x + cw, y + ch, 12, panelPaint);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(13));
        smallPaint.setColor(0xB0C8D8FF);
        canvas.drawText(label, x + cw / 2f, y + sp(18), smallPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(26));
        textPaint.setColor(color);
        canvas.drawText(value, x + cw / 2f, y + ch - sp(8), textPaint);
    }

    private void drawBoard(Canvas canvas, long now) {
        panelPaint.setColor(0xB00C122B);
        roundRect(canvas, boardX - 10, boardY - 10, boardX + boardSize + 10, boardY + boardSize + 10, 18, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x664DABF7);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, boardX - 10, boardY - 10, boardX + boardSize + 10, boardY + boardSize + 10, 18, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        linePaint.setColor(0x222F5C88);
        linePaint.setStrokeWidth(1);
        for (int i = 1; i < GameEngine.SIZE; i++) {
            int p = boardX + i * cell;
            canvas.drawLine(p, boardY, p, boardY + boardSize, linePaint);
            int q = boardY + i * cell;
            canvas.drawLine(boardX, q, boardX + boardSize, q, linePaint);
        }

        // Highlight reachable cells when a ball is selected
        if (phase == Phase.PLAYING && selectedR >= 0) {
            for (int[] rc : reachable) {
                float cx = cellCenterX(rc[1]);
                float cy = cellCenterY(rc[0]);
                panelPaint.setColor(0x334DD0E1);
                roundRect(canvas, cx - cell * 0.42f, cy - cell * 0.42f,
                        cx + cell * 0.42f, cy + cell * 0.42f, 8, panelPaint);
                accentPaint.setStyle(Paint.Style.STROKE);
                accentPaint.setColor(0x804DD0E1);
                accentPaint.setStrokeWidth(2);
                roundRect(canvas, cx - cell * 0.42f, cy - cell * 0.42f,
                        cx + cell * 0.42f, cy + cell * 0.42f, 8, accentPaint);
                accentPaint.setStyle(Paint.Style.FILL);
            }
            // Dashed guide line from selected ball to cursor
            if (engine.canMove(selectedR, selectedC, cursorR, cursorC)) {
                drawGuide(canvas, cellCenterX(selectedC), cellCenterY(selectedR),
                        cellCenterX(cursorC), cellCenterY(cursorR), now);
            }
        }

        // Draw balls
        for (int r = 0; r < GameEngine.SIZE; r++) {
            for (int c = 0; c < GameEngine.SIZE; c++) {
                Ball b = engine.board[r][c];
                if (b == null) continue;
                float t = Math.min(1f, Math.max(0f, (now - b.animStart) / (float) b.animDuration));
                float ease = 1 - (1 - t) * (1 - t) * (1 - t);
                float cx = cellCenterX(b.fromCol + (c - b.fromCol) * ease);
                float cy = cellCenterY(b.fromRow + (r - b.fromRow) * ease);
                float spawnT = Math.min(1f, (now - b.bornAt) / 240f);
                float spawnScale = spawnT < 1 ? 0.4f + 0.6f * (1 - (1 - spawnT) * (1 - spawnT)) : 1f;
                float breathe = 1f + 0.02f * (float) Math.sin(now * 0.002 + b.id);
                boolean focused = phase == Phase.PLAYING && cursorR == r && cursorC == c;
                boolean selected = selectedR == r && selectedC == c;
                int mood = b.mood;
                if (now >= b.moodUntil) mood = (focused || selected) ? Ball.MOOD_AWAKE : Ball.MOOD_SLEEP;
                if (mood == Ball.MOOD_AWAKE && focused && !greeted.contains(b.id)) {
                    greeted.add(b.id);
                    b.say(WAKE_LINES[(int) (b.id % WAKE_LINES.length)], now, 1300);
                }
                drawBall(canvas, cx, cy, cell * 0.42f * spawnScale * breathe, b, mood, focused, selected, now);
            }
        }

        // Draw disappearing balls
        for (Vanish v : vanishing) {
            float t = Math.min(1f, (now - v.start) / 520f);
            float ease = 1 - (1 - t) * (1 - t);
            float cx = cellCenterX(v.col);
            float cy = cellCenterY(v.row) - ease * cell * 0.7f;
            float scale = (1 - ease * 0.85f) * (1 + 0.18f * (float) Math.sin(t * Math.PI));
            int saved = beginAlpha(canvas, 1 - t);
            drawBall(canvas, cx, cy, cell * 0.42f * Math.max(0.05f, scale), v.ball,
                    Ball.MOOD_PAIN, false, false, now);
            drawSpeech(canvas, cx, cy - cell * 0.45f, v.speech, 1 - t, cell);
            canvas.restoreToCount(saved);
        }

        // Cursor frame on top
        if (phase == Phase.PLAYING) {
            float cx = cellCenterX(cursorC);
            float cy = cellCenterY(cursorR);
            float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.006);
            glowPaint.setShadowLayer(14 + 6 * pulse, 0, 0, 0xAA4DD0E1);
            accentPaint.setStyle(Paint.Style.STROKE);
            accentPaint.setColor(selectedR >= 0 ? 0xFFFFD43B : 0xFF4DD0E1);
            accentPaint.setStrokeWidth(3.5f + pulse);
            roundRect(canvas, cx - cell * 0.48f, cy - cell * 0.48f,
                    cx + cell * 0.48f, cy + cell * 0.48f, 10, accentPaint);
            glowPaint.setShadowLayer(0, 0, 0, 0);
            accentPaint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawGuide(Canvas canvas, float x1, float y1, float x2, float y2, long now) {
        accentPaint.setColor(0xAAFFD43B);
        accentPaint.setStrokeWidth(3);
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist < 1) return;
        float dash = 12;
        float gap = 10;
        float offset = (now * 0.04f) % (dash + gap);
        for (float d = offset; d < dist; d += dash + gap) {
            float s = d / dist;
            float e = Math.min(1f, (d + dash) / dist);
            canvas.drawLine(x1 + dx * s, y1 + dy * s, x1 + dx * e, y1 + dy * e, accentPaint);
        }
    }

    private void drawBall(Canvas canvas, float cx, float cy, float radius, Ball b, int mood,
                          boolean focused, boolean selected, long now) {
        boolean wild = b.color == Ball.WILD;
        int idx = wild ? 0 : Math.max(0, Math.min(5, b.color - 1));
        int light = wild ? 0xFFFFFFFF : BALL_LIGHT[idx];
        int dark = wild ? 0xFFDEE2E6 : BALL_DARK[idx];
        int base = wild ? 0xFFF8F9FA : BALL_LIGHT[idx];

        if (focused || selected) {
            glowPaint.setShadowLayer(18, 0, 0, selected ? 0xAAFFD43B : 0x664DD0E1);
            glowPaint.setColor(base);
            canvas.drawCircle(cx, cy, radius + 1, glowPaint);
            glowPaint.setShadowLayer(0, 0, 0, 0);
        }

        ballPaint.setShader(new RadialGradient(cx - radius * 0.3f, cy - radius * 0.35f,
                radius * 0.15f, cx, cy, radius,
                new long[]{lighten(light), base, dark}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, ballPaint);
        ballPaint.setShader(null);

        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setStrokeWidth(wild ? 3 : 1.5f);
        accentPaint.setColor(wild ? 0xFFFFD43B : 0x30FFFFFF);
        canvas.drawCircle(cx, cy, radius - 1, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        // Glossy highlight
        ballPaint.setColor(0x55FFFFFF);
        canvas.drawOval(new RectF(cx - radius * 0.42f, cy - radius * 0.62f,
                cx - radius * 0.02f, cy - radius * 0.32f), ballPaint);

        float eyeOffset = radius * 0.28f;
        float eyeY = cy - radius * 0.06f;
        if (wild) {
            // White wild ball gets a four-point star sparkle
            accentPaint.setColor(0xFFFFC078);
            Path star = new Path();
            float s = radius * 0.30f;
            star.moveTo(cx, cy - s * 1.35f);
            star.lineTo(cx + s * 0.35f, cy - s * 0.35f);
            star.lineTo(cx + s * 1.35f, cy);
            star.lineTo(cx + s * 0.35f, cy + s * 0.35f);
            star.lineTo(cx, cy + s * 1.35f);
            star.lineTo(cx - s * 0.35f, cy + s * 0.35f);
            star.lineTo(cx - s * 1.35f, cy);
            star.lineTo(cx - s * 0.35f, cy - s * 0.35f);
            star.close();
            canvas.drawPath(star, accentPaint);
        }

        if (mood == Ball.MOOD_SLEEP) {
            // Closed sleepy eyes (two gentle arcs)
            accentPaint.setStyle(Paint.Style.STROKE);
            accentPaint.setColor(0xCC1A1A2E);
            accentPaint.setStrokeWidth(Math.max(2, radius * 0.09f));
            for (int side : new int[]{-1, 1}) {
                float ex = cx + side * eyeOffset;
                canvas.drawArc(ex - radius * 0.17f, eyeY - radius * 0.10f,
                        ex + radius * 0.17f, eyeY + radius * 0.14f, 200, 140, false, accentPaint);
            }
            accentPaint.setStyle(Paint.Style.FILL);
            ballPaint.setColor(0xAA1A1A2E);
            canvas.drawCircle(cx, cy + radius * 0.32f, radius * 0.09f, ballPaint);
            if (wild) {
                smallPaint.setTextAlign(Paint.Align.CENTER);
                smallPaint.setTextSize(radius * 0.42f);
                smallPaint.setColor(0x991A1A2E);
                canvas.drawText("Z", cx + radius * 0.6f, cy - radius * 0.45f, smallPaint);
            }
        } else if (mood == Ball.MOOD_PAIN) {
            // X eyes + wavy mouth
            accentPaint.setStyle(Paint.Style.STROKE);
            accentPaint.setColor(0xFF1A1A2E);
            accentPaint.setStrokeWidth(Math.max(2, radius * 0.11f));
            for (int side : new int[]{-1, 1}) {
                float ex = cx + side * eyeOffset;
                float d = radius * 0.13f;
                canvas.drawLine(ex - d, eyeY - d, ex + d, eyeY + d, accentPaint);
                canvas.drawLine(ex + d, eyeY - d, ex - d, eyeY + d, accentPaint);
            }
            canvas.drawArc(cx - radius * 0.22f, cy + radius * 0.16f,
                    cx + radius * 0.22f, cy + radius * 0.48f, 190, 160, false, accentPaint);
            accentPaint.setStyle(Paint.Style.FILL);
        } else {
            // Awake / happy: eyes follow the remote cursor
            float lookX = 0, lookY = 0;
            if (cursorR >= 0 && cursorC >= 0) {
                float dirX = cellCenterX(cursorC) - cx;
                float dirY = cellCenterY(cursorR) - cy;
                float len = (float) Math.sqrt(dirX * dirX + dirY * dirY);
                if (len > 1) {
                    lookX = dirX / len * radius * 0.05f;
                    lookY = dirY / len * radius * 0.05f;
                }
            }
            for (int side : new int[]{-1, 1}) {
                float ex = cx + side * eyeOffset;
                ballPaint.setColor(0xFFFFFFFF);
                canvas.drawCircle(ex, eyeY, radius * 0.18f, ballPaint);
                ballPaint.setColor(0xFF141828);
                canvas.drawCircle(ex + lookX, eyeY + lookY, radius * 0.095f, ballPaint);
            }
            accentPaint.setStyle(Paint.Style.STROKE);
            accentPaint.setColor(0xCC1A1A2E);
            accentPaint.setStrokeWidth(Math.max(2, radius * 0.08f));
            canvas.drawArc(cx - radius * 0.20f, cy + radius * 0.14f,
                    cx + radius * 0.20f, cy + radius * 0.44f, 10, 160, false, accentPaint);
            accentPaint.setStyle(Paint.Style.FILL);
        }

        if (b.hasSpeech(now) && mood != Ball.MOOD_PAIN) {
            drawSpeech(canvas, cx, cy - radius * 1.45f, b.speech,
                    Math.min(1f, (b.speechUntil - now) / 300f), cell);
        }
    }

    private void drawSpeech(Canvas canvas, float cx, float cy, String text, float alpha, float cellSize) {
        if (text == null || alpha <= 0) return;
        int saved = beginAlpha(canvas, alpha);
        float size = Math.max(13, cellSize * 0.30f);
        smallPaint.setTextSize(size);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setColor(0xFF1A1A2E);
        float tw = smallPaint.measureText(text);
        float bw = tw + size * 0.9f;
        float bh = size * 1.55f;
        float bx = Math.max(boardX, Math.min(boardX + boardSize - bw, cx - bw / 2));
        float by = cy - bh;
        if (by < boardY) by = cy + cellSize * 0.35f;
        panelPaint.setColor(0xF0FFFFFF);
        roundRect(canvas, bx, by, bx + bw, by + bh, 10, panelPaint);
        smallPaint.setColor(0xFF1A1A2E);
        canvas.drawText(text, bx + bw / 2, by + bh * 0.72f, smallPaint);
        canvas.restoreToCount(saved);
    }

    private void drawPanel(Canvas canvas, long now) {
        int y = boardY;
        int cardH = (boardSize - 3 * 24) / 4;

        drawCard(canvas, panelX, y, panelW, cardH, "遥控器操作", new String[]{
                "方向键    移动光标",
                "OK 键     选中小球 / 确认落点",
                "返回键    取消选中 / 主菜单",
                "菜单键    暂停 / 继续"
        }, 0xFF74C0FC);

        y += cardH + 24;
        String statusLine;
        if (selectedR >= 0) {
            Ball b = engine.board[selectedR][selectedC];
            String cname = b != null && b.color == Ball.WILD ? "万能球" :
                    (b != null ? COLOR_NAMES[b.color] + "色球" : "");
            statusLine = "已选中：" + cname + " · 可落点 " + reachable.size() + " 处";
        } else {
            statusLine = "未选中球 · 剩余空格 " + engine.emptyCount();
        }
        drawCard(canvas, panelX, y, panelW, cardH, "当前状态", new String[]{
                statusLine,
                now < hintUntil ? hint : "把 5 颗以上同色球连成一线",
                "本局步数 " + engine.moves + " · 最大一次消除 " + engine.bestCombo + " 球",
                lastEvent
        }, 0xFFFFD43B);

        y += cardH + 24;
        drawCard(canvas, panelX, y, panelW, cardH, "玩法速览", new String[]{
                "横 / 竖 / 斜 5 连即消除",
                "白色发光球可充当任意颜色",
                "无效移动会额外增加 3 颗球",
                "得分 = 10 + (消除数 - 5) × 5"
        }, 0xFF69DB7C);

        y += cardH + 24;
        drawCard(canvas, panelX, y, panelW, cardH, "小贴士", new String[]{
                "选中球后，浅蓝色格为可落点",
                "移动路线不能被其他小球挡住",
                "一次交叉消除多条线分数更高",
                "声音：" + (soundEnabled ? "开" : "关") + " · 难度：" + difficulty.label
        }, 0xFFB197FC);
    }

    private void drawCard(Canvas canvas, int x, int y, int cw, int ch, String title, String[] lines, int accent) {
        panelPaint.setColor(0x90141C42);
        roundRect(canvas, x, y, x + cw, y + ch, 16, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x334DABF7);
        accentPaint.setStrokeWidth(2);
        roundRect(canvas, x, y, x + cw, y + ch, 16, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        accentPaint.setColor(accent);
        roundRect(canvas, x + 16, y + 14, x + 22, y + ch - 14, 3, accentPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(sp(19));
        textPaint.setColor(accent);
        canvas.drawText(title, x + 36, y + sp(27), textPaint);

        smallPaint.setTextAlign(Paint.Align.LEFT);
        float lh = Math.min(sp(24), (ch - sp(44)) / (float) Math.max(1, lines.length));
        float fontSize = Math.min(sp(16), lh * 0.80f);
        smallPaint.setTextSize(fontSize);
        smallPaint.setColor(0xE6E8F0FF);
        for (int i = 0; i < lines.length; i++) {
            canvas.drawText(lines[i], x + 36, y + sp(44) + lh * i + fontSize * 0.2f, smallPaint);
        }
    }

    private void drawBottomBar(Canvas canvas, long now) {
        int y = h - bottomBarH;
        panelPaint.setColor(0x800E1636);
        canvas.drawRect(0, y, w, h, panelPaint);
        accentPaint.setColor(0x334DABF7);
        canvas.drawRect(0, y, w, y + 2, accentPaint);

        smallPaint.setTextAlign(Paint.Align.LEFT);
        smallPaint.setTextSize(sp(16));
        smallPaint.setColor(0xBFD4F0FF);
        String stage = selectedR >= 0 ? "选择落点（OK 确认 / 返回 取消）" : "选择要移动的小球";
        canvas.drawText("● " + stage, 48, y + bottomBarH * 0.64f, smallPaint);

        smallPaint.setTextAlign(Paint.Align.RIGHT);
        smallPaint.setColor(0xFF74C0FC);
        canvas.drawText("搞怪碰碰球 TV · 遥控器适配", w - 48, y + bottomBarH * 0.64f, smallPaint);
    }

    private void drawEffects(Canvas canvas, long now) {
        for (Particle p : particles) {
            float t = (now - p.start) / (float) p.life;
            if (t >= 1) continue;
            float seconds = (now - p.start) / 1000f;
            float px = p.x + p.vx * seconds;
            float py = p.y + p.vy * seconds + 180 * seconds * seconds;
            int saved = beginAlpha(canvas, 1 - t);
            ballPaint.setColor(p.color);
            canvas.drawCircle(px, py, Math.max(1, cell * 0.12f * (1 - t)), ballPaint);
            canvas.restoreToCount(saved);
        }
        for (FloatText ft : floatTexts) {
            float t = (now - ft.start) / 1100f;
            if (t >= 1) continue;
            int saved = beginAlpha(canvas, 1 - t);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(sp(34));
            textPaint.setColor(ft.color);
            glowPaint.setShadowLayer(10, 0, 0, 0xAA000000);
            canvas.drawText(ft.text, ft.x, ft.y - t * sp(60), textPaint);
            glowPaint.setShadowLayer(0, 0, 0, 0);
            canvas.restoreToCount(saved);
        }
    }

    private int beginAlpha(Canvas canvas, float alpha) {
        return canvas.saveLayerAlpha(0, 0, w, h,
                (int) (255 * Math.max(0f, Math.min(1f, alpha))), Canvas.ALL_SAVE_FLAG);
    }

    private void drawMenu(Canvas canvas, long now) {
        canvas.drawARGB(190, 6, 10, 26);
        int cardW = Math.min(w - 120, sp(520));
        int cardH = sp(500);
        int x = (w - cardW) / 2;
        int y = (h - cardH) / 2;

        panelPaint.setColor(0xF0141C42);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x8851CF66);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(46));
        textPaint.setColor(0xFFFFD43B);
        canvas.drawText("搞怪碰碰球", w / 2f, y + sp(78), textPaint);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(18));
        smallPaint.setColor(0xAAD8E8FF);
        canvas.drawText("ANDROID TV 版 · 5 连消除 · 遥控器操作", w / 2f, y + sp(112), smallPaint);

        String available = ota.cachedLatestVersion();
        String otaLabel = available.isEmpty() ? "OTA 检查更新" : "OTA 更新：发现 v" + available;
        String[] items = {
                "开始游戏",
                "难度：" + difficulty.label + "  (OK 切换)",
                "音效：" + (soundEnabled ? "开" : "关"),
                "玩法说明",
                "最高分：" + Math.max(bestScore, engine.score),
                otaLabel
        };
        float itemY = y + sp(156);
        float step = sp(54);
        for (int i = 0; i < items.length; i++) {
            float iy = itemY + i * step;
            boolean active = i == menuIndex;
            if (active) {
                panelPaint.setColor(0x664DD0E1);
                roundRect(canvas, x + 36, iy - sp(38), x + cardW - 36, iy + sp(14), 14, panelPaint);
                accentPaint.setStyle(Paint.Style.STROKE);
                accentPaint.setColor(0xFF4DD0E1);
                accentPaint.setStrokeWidth(2.5f);
                roundRect(canvas, x + 36, iy - sp(38), x + cardW - 36, iy + sp(14), 14, accentPaint);
                accentPaint.setStyle(Paint.Style.FILL);
            }
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(sp(26));
            textPaint.setColor(active ? 0xFFFFFFFF : 0xB8C8E8FF);
            canvas.drawText(items[i], w / 2f, iy, textPaint);
        }

        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(15));
        smallPaint.setColor(0x88A8C8FF);
        canvas.drawText("方向键选择 · OK 确认", w / 2f, y + cardH - sp(24), smallPaint);
    }

    private void drawHelp(Canvas canvas) {
        canvas.drawARGB(210, 6, 10, 26);
        int cardW = Math.min(w - 120, sp(820));
        int cardH = sp(520);
        int x = (w - cardW) / 2;
        int y = (h - cardH) / 2;
        panelPaint.setColor(0xF0141C42);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x8851CF66);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(38));
        textPaint.setColor(0xFFFFD43B);
        canvas.drawText("玩法说明", w / 2f, y + sp(70), textPaint);

        String[] lines = {
                "1. 方向键移动光标，OK 选中一颗小球；再按方向键选浅蓝色落点，OK 确认移动。",
                "2. 小球只能沿横、竖、斜直线移动，路线不能被其他小球挡住。",
                "3. 将 5 颗及以上同色球连成横、竖或斜线即可消除（交叉线可同时消除）。",
                "4. 白色发光球是万能球，可替代任意颜色；交叉点上也能同时代表不同颜色。",
                "5. 一次移动若没能消除任何球，棋盘会随机新增 3 颗球。",
                "6. 得分：一次消除 5 颗得 10 分，每多消 1 颗加 5 分。",
                "7. 棋盘被塞满、无法再移动小球时游戏结束。",
                "8. 小球平时闭眼睡觉，被光标照到会睁眼打招呼；消除时会鬼叫着消失。"
        };
        smallPaint.setTextAlign(Paint.Align.LEFT);
        smallPaint.setTextSize(sp(19));
        smallPaint.setColor(0xE6EEF8FF);
        float lineH = sp(46);
        for (int i = 0; i < lines.length; i++) {
            canvas.drawText(lines[i], x + 48, y + sp(128) + i * lineH, smallPaint);
        }
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(20));
        textPaint.setColor(0xFF4DD0E1);
        canvas.drawText("按 OK 或 返回键 回到主菜单", w / 2f, y + cardH - sp(32), textPaint);
    }

    private void drawOverlay(Canvas canvas, String title, String subtitle, long now) {
        canvas.drawARGB(180, 6, 10, 26);
        int cardW = Math.min(w - 120, sp(560));
        int cardH = sp(220);
        int x = (w - cardW) / 2;
        int y = (h - cardH) / 2;
        panelPaint.setColor(0xF0141C42);
        roundRect(canvas, x, y, x + cardW, y + cardH, 26, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x884DD0E1);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, x, y, x + cardW, y + cardH, 26, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(42));
        textPaint.setColor(0xFFFFD43B);
        canvas.drawText(title, w / 2f, y + sp(96), textPaint);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(20));
        smallPaint.setColor(0xCCE0F0FF);
        canvas.drawText(subtitle, w / 2f, y + sp(155), smallPaint);
    }

    private void drawGameOver(Canvas canvas, long now) {
        canvas.drawARGB(200, 6, 10, 26);
        int cardW = Math.min(w - 120, sp(600));
        int cardH = sp(400);
        int x = (w - cardW) / 2;
        int y = (h - cardH) / 2;
        panelPaint.setColor(0xF0141C42);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x88FF6B7A);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(44));
        textPaint.setColor(0xFFFF6B7A);
        canvas.drawText("小球把棋盘塞满啦！", w / 2f, y + sp(78), textPaint);

        textPaint.setTextSize(sp(34));
        textPaint.setColor(0xFFFFD43B);
        canvas.drawText("本局得分  " + engine.score, w / 2f, y + sp(142), textPaint);

        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(20));
        smallPaint.setColor(0xCCE0F0FF);
        canvas.drawText("最高分 " + Math.max(bestScore, engine.score) +
                        "  ·  步数 " + engine.moves +
                        "  ·  最大消除 " + engine.bestCombo + " 球", w / 2f, y + sp(190), smallPaint);

        String[] items = {"再来一局", "返回主菜单"};
        for (int i = 0; i < items.length; i++) {
            float iy = y + sp(248) + i * sp(62);
            boolean active = i == overIndex;
            if (active) {
                panelPaint.setColor(0x664DD0E1);
                roundRect(canvas, x + 60, iy - sp(36), x + cardW - 60, iy + sp(16), 14, panelPaint);
            }
            textPaint.setTextSize(sp(26));
            textPaint.setColor(active ? 0xFFFFFFFF : 0xB8C8E8FF);
            canvas.drawText(items[i], w / 2f, iy, textPaint);
        }
    }

    // ---------------------------------------------------------------- input

    /** Remote / keyboard key handling forwarded from Activity. */
    public boolean onRemoteKey(int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        long now = System.currentTimeMillis();

        if (phase == Phase.HELP) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                phase = Phase.MENU;
                sound.click();
            }
            return true;
        }

        if (phase == Phase.OTA) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE
                    || isConfirm(keyCode)) {
                phase = Phase.MENU;
                sound.click();
            }
            return true;
        }

        if (phase == Phase.MENU) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                menuIndex = (menuIndex + 5) % 6;
                sound.click();
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                menuIndex = (menuIndex + 1) % 6;
                sound.click();
            } else if (isConfirm(keyCode)) {
                runMenuAction();
            } else if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                return false;
            }
            return true;
        }

        if (phase == Phase.GAMEOVER) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                overIndex = 1 - overIndex;
                sound.click();
            } else if (isConfirm(keyCode)) {
                if (overIndex == 0) startGame();
                else phase = Phase.MENU;
                sound.select();
            } else if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                phase = Phase.MENU;
                sound.click();
            }
            return true;
        }

        if (phase == Phase.PAUSED) {
            if (isConfirm(keyCode) || keyCode == KeyEvent.KEYCODE_MENU
                    || keyCode == KeyEvent.KEYCODE_BACK) {
                phase = Phase.PLAYING;
                sound.click();
            }
            return true;
        }

        // PLAYING
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            phase = Phase.PAUSED;
            sound.click();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (selectedR >= 0) {
                clearSelection();
                sound.click();
            } else {
                phase = Phase.MENU;
                sound.click();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) moveCursor(-1, 0);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) moveCursor(1, 0);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) moveCursor(0, -1);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) moveCursor(0, 1);
        else if (isConfirm(keyCode)) confirmAt(cursorR, cursorC, now);
        return true;
    }

    private boolean isConfirm(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_SPACE;
    }

    private void moveCursor(int dr, int dc) {
        int nr = Math.max(0, Math.min(GameEngine.SIZE - 1, cursorR + dr));
        int nc = Math.max(0, Math.min(GameEngine.SIZE - 1, cursorC + dc));
        if (nr != cursorR || nc != cursorC) {
            cursorR = nr;
            cursorC = nc;
            sound.click();
        }
    }

    private void runMenuAction() {
        sound.select();
        switch (menuIndex) {
            case 0:
                startGame();
                break;
            case 1:
                GameEngine.Difficulty[] ds = GameEngine.Difficulty.values();
                difficulty = ds[(difficulty.ordinal() + 1) % ds.length];
                prefs.edit().putString("difficulty", difficulty.name()).apply();
                engine.newGame(difficulty);
                break;
            case 2:
                soundEnabled = !soundEnabled;
                sound.enabled = soundEnabled;
                prefs.edit().putBoolean("sound", soundEnabled).apply();
                break;
            case 3:
                phase = Phase.HELP;
                break;
            case 4:
                showHint("当前最高分 " + Math.max(bestScore, engine.score));
                break;
            case 5:
                startOtaCheck();
                break;
        }
    }

    private void startOtaCheck() {
        phase = Phase.OTA;
        otaProgress = -1;
        otaStatus = "正在检查最新版本...\n" +
                (ota.getOtaUrl().isEmpty()
                        ? "未配置更新源，请用 ADB 设置 OTA 地址" : ota.getOtaUrl());
        ota.check(new OtaUpdateManager.CheckCallback() {
            @Override public void onUpdateFound(final String version, final String apkUrl) {
                otaStatus = "发现新版本 v" + version + "，正在下载...";
                otaProgress = 0;
                ota.download(apkUrl, new OtaUpdateManager.DownloadCallback() {
                    @Override public void onProgress(int percent) {
                        otaProgress = percent;
                    }
                    @Override public void onDone(java.io.File apk) {
                        otaProgress = -1;
                        if (!ota.canInstall()) {
                            otaStatus = "下载完成，但需要安装未知应用权限：\n" +
                                    "adb shell pm grant " + getContext().getPackageName() +
                                    " android.permission.REQUEST_INSTALL_PACKAGES";
                            sound.fail();
                            return;
                        }
                        otaStatus = "下载完成，正在安装 v" + version + "...";
                        sound.clear(5);
                        ota.install(apk);
                    }
                    @Override public void onError(String message) {
                        otaProgress = -1;
                        otaStatus = message;
                        sound.fail();
                    }
                });
            }
            @Override public void onUpToDate() {
                otaStatus = "当前已是最新版本，无需更新";
                sound.select();
            }
            @Override public void onError(String message) {
                otaStatus = message + "\n可按返回键回到主菜单";
                sound.fail();
            }
        });
    }

    private void drawOtaOverlay(Canvas canvas, long now) {
        canvas.drawARGB(210, 6, 10, 26);
        int cardW = Math.min(w - 120, sp(760));
        int cardH = sp(340);
        int x = (w - cardW) / 2;
        int y = (h - cardH) / 2;
        panelPaint.setColor(0xF0141C42);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, panelPaint);
        accentPaint.setStyle(Paint.Style.STROKE);
        accentPaint.setColor(0x8851CF66);
        accentPaint.setStrokeWidth(3);
        roundRect(canvas, x, y, x + cardW, y + cardH, 28, accentPaint);
        accentPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(40));
        textPaint.setColor(0xFFFFD43B);
        canvas.drawText("OTA 在线更新", w / 2f, y + sp(72), textPaint);

        smallPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextSize(sp(20));
        smallPaint.setColor(0xE6EEF8FF);
        String[] lines = otaStatus.split("\n");
        float lineH = sp(34);
        for (int i = 0; i < lines.length && i < 4; i++) {
            canvas.drawText(lines[i], w / 2f, y + sp(130) + i * lineH, smallPaint);
        }

        if (otaProgress >= 0) {
            int barW = (int) (cardW * 0.78f);
            int barX = (w - barW) / 2;
            int barY = y + sp(250);
            panelPaint.setColor(0x401B264E);
            roundRect(canvas, barX, barY, barX + barW, barY + sp(18), 9, panelPaint);
            accentPaint.setColor(0xFF51CF66);
            roundRect(canvas, barX, barY,
                    barX + Math.max(8, barW * otaProgress / 100f), barY + sp(18), 9, accentPaint);
            textPaint.setTextSize(sp(18));
            textPaint.setColor(0xFFFFFFFF);
            canvas.drawText(otaProgress + "%", w / 2f, barY + sp(50), textPaint);
        }

        smallPaint.setTextSize(sp(16));
        smallPaint.setColor(0x88A8C8FF);
        canvas.drawText("按 OK 或 返回键 回到主菜单", w / 2f, y + cardH - sp(22), smallPaint);
    }

    public void startGame() {
        engine.newGame(difficulty);
        vanishing.clear();
        particles.clear();
        floatTexts.clear();
        greeted.clear();
        clearSelection();
        cursorR = GameEngine.SIZE / 2;
        cursorC = GameEngine.SIZE / 2;
        phase = Phase.PLAYING;
        lastEvent = "新的一局开始，随机生成 " + engine.ballCount() + " 颗球";
        showHint("选中一颗球，再选浅蓝色落点");
        sound.select();
    }

    private void clearSelection() {
        selectedR = -1;
        selectedC = -1;
        reachable = new ArrayList<>();
    }

    private void confirmAt(int r, int c, long now) {
        if (selectedR < 0) {
            if (engine.board[r][c] == null) {
                showHint("这里没有球，请选一颗彩色小球");
                sound.fail();
                return;
            }
            selectedR = r;
            selectedC = c;
            reachable = engine.reachableFrom(r, c);
            Ball b = engine.board[r][c];
            b.setMood(Ball.MOOD_AWAKE, now, 3000);
            b.say(WAKE_LINES[(int) (b.id % WAKE_LINES.length)], now, 1400);
            sound.select();
            showHint("可移动到 " + reachable.size() + " 处浅蓝格，OK 确认");
            return;
        }

        if (r == selectedR && c == selectedC) {
            clearSelection();
            sound.click();
            showHint("已取消选中");
            return;
        }
        if (engine.board[r][c] != null) {
            selectedR = r;
            selectedC = c;
            reachable = engine.reachableFrom(r, c);
            engine.board[r][c].setMood(Ball.MOOD_AWAKE, now, 3000);
            sound.select();
            showHint("改选这颗球，可落点 " + reachable.size() + " 处");
            return;
        }
        if (!engine.canMove(selectedR, selectedC, r, c)) {
            showHint("路径被其他小球挡住，只能直线移动");
            sound.fail();
            return;
        }

        int sr = selectedR;
        int sc = selectedC;
        clearSelection();
        GameEngine.MoveResult res = engine.move(sr, sc, r, c, now);
        if (!res.valid) return;

        if (res.eliminated) {
            float sumX = 0, sumY = 0;
            for (Ball b : res.cleared) {
                int[] pos = res.clearedAt.get(b);
                Vanish v = new Vanish(b, pos != null ? pos[0] : r, pos != null ? pos[1] : c, now);
                vanishing.add(v);
                sumX += cellCenterX(v.col);
                sumY += cellCenterY(v.row);
                for (int k = 0; k < 6; k++) {
                    particles.add(new Particle(cellCenterX(v.col), cellCenterY(v.row),
                            b.color == Ball.WILD ? 0xFFFFD43B : BALL_LIGHT[Math.min(5, b.color - 1)], now));
                }
            }
            float cx = sumX / Math.max(1, res.cleared.size());
            float cy = sumY / Math.max(1, res.cleared.size());
            floatTexts.add(new FloatText("+" + res.gained + "  " +
                    (res.clearedCount >= 8 ? "太棒了!" : res.clearedCount >= 6 ? "漂亮!" : "消除!"),
                    cx, cy, now, 0xFFFFD43B));
            lastEvent = "消除 " + res.clearedCount + " 颗球，+" + res.gained + " 分";
            showHint("消除 " + res.clearedCount + " 颗！+" + res.gained + " 分");
            sound.clear(res.clearedCount);
            if (engine.score > bestScore) {
                bestScore = engine.score;
                prefs.edit().putInt("best_score", bestScore).apply();
            }
        } else {
            for (Ball b : res.spawned) {
                b.setMood(Ball.MOOD_HAPPY, now, 500);
            }
            lastEvent = "未消除，新增 " + res.spawned.size() + " 颗球";
            showHint("没能消除，新增 " + res.spawned.size() + " 颗球");
            sound.move();
        }
        if (res.gameOver) {
            phase = Phase.GAMEOVER;
            overIndex = 0;
            sound.gameOver();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_DOWN) return true;
        if (phase != Phase.PLAYING) return true;
        int c = (int) ((event.getX() - boardX) / cell);
        int r = (int) ((event.getY() - boardY) / cell);
        if (!engine.inBounds(r, c)) return true;
        cursorR = r;
        cursorC = c;
        confirmAt(r, c, System.currentTimeMillis());
        return true;
    }

    private void showHint(String text) {
        hint = text;
        hintUntil = System.currentTimeMillis() + 2600;
    }

    private void prune(long now) {
        for (int i = vanishing.size() - 1; i >= 0; i--) {
            if (now - vanishing.get(i).start > 600) vanishing.remove(i);
        }
        for (int i = particles.size() - 1; i >= 0; i--) {
            if (now - particles.get(i).start > particles.get(i).life) particles.remove(i);
        }
        for (int i = floatTexts.size() - 1; i >= 0; i--) {
            if (now - floatTexts.get(i).start > 1100) floatTexts.remove(i);
        }
        // Wake up sleepy balls briefly now and then
        if (phase == Phase.PLAYING && random.nextInt(90) == 0) {
            for (int r = 0; r < GameEngine.SIZE; r++) {
                for (int c = 0; c < GameEngine.SIZE; c++) {
                    Ball b = engine.board[r][c];
                    if (b != null && now > b.moodUntil && random.nextInt(40) == 0) {
                        b.setMood(Ball.MOOD_AWAKE, now, 900);
                        break;
                    }
                }
            }
        }
    }

    private float cellCenterX(float col) {
        return boardX + (col + 0.5f) * cell;
    }

    private float cellCenterY(float row) {
        return boardY + (row + 0.5f) * cell;
    }

    private int sp(float dp) {
        float density = getResources().getDisplayMetrics().density;
        // Scale typography for 10-foot TV viewing while staying proportional.
        float scale = Math.min(2.0f, Math.max(1.0f, Math.min(w, h) / 720f));
        return (int) (dp * density * scale);
    }

    private void roundRect(Canvas canvas, float l, float t, float r, float b, float rad, Paint paint) {
        RectF rect = new RectF(l, t, r, b);
        canvas.drawRoundRect(rect, rad, rad, paint);
    }

    private static int lighten(int color) {
        int red = Math.min(255, Color.red(color) + 55);
        int green = Math.min(255, Color.green(color) + 55);
        int blue = Math.min(255, Color.blue(color) + 55);
        return Color.argb(Color.alpha(color), red, green, blue);
    }

    public void release() {
        sound.release();
    }
}
