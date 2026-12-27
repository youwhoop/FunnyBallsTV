package com.workbuddy.funnyballstv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Rules of the classic "Funny Balls" (搞怪碰碰球) puzzle:
 * - 15x15 board, 5 colors plus a rare white wild ball.
 * - Move one ball in a straight line (row / column / diagonal) through empty cells.
 * - 5 or more same-colored balls in a row, column or diagonal are eliminated.
 *   White balls substitute for any color (and can satisfy different lines at an intersection).
 * - A move that eliminates nothing spawns 3 extra balls.
 * - 5 balls = 10 points, every extra ball adds 5 points.
 * - The game ends when no legal move exists.
 */
public class GameEngine {
    public static final int SIZE = 15;
    public static final int MIN_LINE = 5;

    public enum Difficulty {
        EASY("简易", 4, 0.08, 5),
        NORMAL("普通", 5, 0.05, 5),
        HARD("困难", 6, 0.03, 7);

        public final String label;
        public final int colorCount;
        public final double wildChance;
        public final int initialBalls;

        Difficulty(String label, int colorCount, double wildChance, int initialBalls) {
            this.label = label;
            this.colorCount = colorCount;
            this.wildChance = wildChance;
            this.initialBalls = initialBalls;
        }
    }

    public static class MoveResult {
        public boolean valid;
        public boolean eliminated;
        public int gained;
        public int clearedCount;
        public List<Ball> cleared = new ArrayList<>();
        public final Map<Ball, int[]> clearedAt = new HashMap<>();
        public List<Ball> spawned = new ArrayList<>();
        public boolean gameOver;
    }

    public final Ball[][] board = new Ball[SIZE][SIZE];
    private final Random random = new Random();
    private long nextId = 1;

    public Difficulty difficulty = Difficulty.NORMAL;
    public int score = 0;
    public int moves = 0;
    public int bestCombo = 0;

    private static final int[][] DIRS = {{0, 1}, {1, 0}, {1, 1}, {1, -1}};

    public void newGame(Difficulty difficulty) {
        this.difficulty = difficulty;
        clearBoard();
        score = 0;
        moves = 0;
        bestCombo = 0;
        long now = System.currentTimeMillis();
        List<int[]> cells = allCells();
        for (int i = 0; i < difficulty.initialBalls; i++) {
            spawnRandomBall(cells, now);
        }
        // Avoid an accidental pre-made line at start.
        int guard = 0;
        while (!findMatches().isEmpty() && guard++ < 20) {
            clearBoard();
            for (int i = 0; i < difficulty.initialBalls; i++) {
                spawnRandomBall(cells, now);
            }
        }
    }

    public void clearBoard() {
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                board[r][c] = null;
            }
        }
    }

    public boolean inBounds(int r, int c) {
        return r >= 0 && r < SIZE && c >= 0 && c < SIZE;
    }

    public int emptyCount() {
        int n = 0;
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (board[r][c] == null) n++;
            }
        }
        return n;
    }

    public int ballCount() {
        return SIZE * SIZE - emptyCount();
    }

    /** True when a ball can slide straight to an empty cell without crossing any ball. */
    public boolean canMove(int sr, int sc, int tr, int tc) {
        if (!inBounds(sr, sc) || !inBounds(tr, tc)) return false;
        if (board[sr][sc] == null || board[tr][tc] != null) return false;
        if (sr == tr && sc == tc) return false;
        int dr = Integer.signum(tr - sr);
        int dc = Integer.signum(tc - sc);
        if (dr != 0 && dc != 0 && Math.abs(tr - sr) != Math.abs(tc - sc)) return false;
        int steps = Math.max(Math.abs(tr - sr), Math.abs(tc - sc));
        for (int i = 1; i < steps; i++) {
            if (board[sr + dr * i][sc + dc * i] != null) return false;
        }
        return true;
    }

    public List<int[]> reachableFrom(int r, int c) {
        List<int[]> result = new ArrayList<>();
        if (!inBounds(r, c) || board[r][c] == null) return result;
        for (int d = 0; d < 4; d++) {
            int dr = DIRS[d][0];
            int dc = DIRS[d][1];
            for (int sign = -1; sign <= 1; sign += 2) {
                int rr = r + dr * sign;
                int cc = c + dc * sign;
                while (inBounds(rr, cc) && board[rr][cc] == null) {
                    result.add(new int[]{rr, cc});
                    rr += dr * sign;
                    cc += dc * sign;
                }
            }
        }
        return result;
    }

    public boolean hasAnyLegalMove() {
        if (emptyCount() == 0) return false;
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (board[r][c] != null && !reachableFrom(r, c).isEmpty()) return true;
            }
        }
        return false;
    }

    /** Find every ball that participates in any valid 5+ same-color line. */
    public Set<Ball> findMatches() {
        Set<Ball> matched = new HashSet<>();
        int colorCount = difficulty.colorCount;
        for (int d = 0; d < 4; d++) {
            int dr = DIRS[d][0];
            int dc = DIRS[d][1];
            for (int r = 0; r < SIZE; r++) {
                for (int c = 0; c < SIZE; c++) {
                    if (board[r][c] == null) continue;
                    int pr = r - dr;
                    int pc = c - dc;
                    if (inBounds(pr, pc) && board[pr][pc] != null) continue;
                    // Length of the continuous non-empty run starting at (r, c).
                    int len = 0;
                    while (inBounds(r + dr * len, c + dc * len)
                            && board[r + dr * len][c + dc * len] != null) {
                        len++;
                    }
                    for (int start = 0; start < len; start++) {
                        for (int end = start + MIN_LINE - 1; end < len; end++) {
                            if (segmentMatches(r + dr * start, c + dc * start, dr, dc,
                                    end - start + 1, colorCount)) {
                                for (int k = start; k <= end; k++) {
                                    matched.add(board[r + dr * k][c + dc * k]);
                                }
                            }
                        }
                    }
                }
            }
        }
        return matched;
    }

    private boolean segmentMatches(int r, int c, int dr, int dc, int length, int colorCount) {
        for (int color = 1; color <= colorCount; color++) {
            boolean ok = true;
            for (int k = 0; k < length; k++) {
                Ball b = board[r + dr * k][c + dc * k];
                if (b == null || (b.color != color && b.color != Ball.WILD)) {
                    ok = false;
                    break;
                }
            }
            if (ok) return true;
        }
        return false;
    }

    public MoveResult move(int sr, int sc, int tr, int tc, long now) {
        MoveResult result = new MoveResult();
        if (!canMove(sr, sc, tr, tc)) return result;
        result.valid = true;

        Ball ball = board[sr][sc];
        board[sr][sc] = null;
        ball.fromRow = sr;
        ball.fromCol = sc;
        ball.animStart = now;
        ball.animDuration = 220L;
        board[tr][tc] = ball;
        moves++;

        Set<Ball> matched = findMatches();
        if (!matched.isEmpty()) {
            result.eliminated = true;
            result.cleared.addAll(matched);
            result.clearedCount = matched.size();
            result.gained = 10 + (matched.size() - MIN_LINE) * 5;
            score += result.gained;
            bestCombo = Math.max(bestCombo, matched.size());
            for (Ball b : matched) {
                for (int r = 0; r < SIZE; r++) {
                    for (int c = 0; c < SIZE; c++) {
                        if (board[r][c] == b) {
                            result.clearedAt.put(b, new int[]{r, c});
                            board[r][c] = null;
                            break;
                        }
                    }
                }
            }
        } else {
            int toSpawn = Math.min(3, emptyCount());
            // Try not to leave a free ready-made line after the penalty spawn.
            for (int attempt = 0; attempt < 12; attempt++) {
                if (attempt > 0) {
                    for (Ball b : result.spawned) {
                        int[] pos = findCell(b);
                        if (pos != null) board[pos[0]][pos[1]] = null;
                    }
                    result.spawned.clear();
                }
                List<int[]> cells = allCells();
                for (int i = 0; i < toSpawn && !cells.isEmpty(); i++) {
                    Ball spawned = spawnRandomBall(cells, now);
                    if (spawned != null) result.spawned.add(spawned);
                }
                if (findMatches().isEmpty()) break;
            }
        }
        result.gameOver = !hasAnyLegalMove();
        return result;
    }

    private Ball spawnRandomBall(List<int[]> cells, long now) {
        if (cells.isEmpty()) return null;
        int idx = random.nextInt(cells.size());
        int[] cell = cells.remove(idx);
        int color;
        if (random.nextDouble() < difficulty.wildChance) {
            color = Ball.WILD;
        } else {
            color = 1 + random.nextInt(difficulty.colorCount);
        }
        Ball b = new Ball(nextId++, color, cell[0], cell[1], now);
        board[cell[0]][cell[1]] = b;
        return b;
    }

    private List<int[]> allCells() {
        List<int[]> cells = new ArrayList<>();
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (board[r][c] == null) cells.add(new int[]{r, c});
            }
        }
        return cells;
    }

    /** Locate a ball on the board (used for pixel-perfect animation). */
    public int[] findCell(Ball target) {
        for (int r = 0; r < SIZE; r++) {
            for (int c = 0; c < SIZE; c++) {
                if (board[r][c] == target) return new int[]{r, c};
            }
        }
        return null;
    }
}
