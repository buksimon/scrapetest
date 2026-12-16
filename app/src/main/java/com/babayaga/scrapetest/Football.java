package com.babayaga.scrapetest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pump and Tap football simulator, spec v3, Model B (the after-goal layer), for Football and vFootball.
 *
 * What it does for one match:
 *   1. Reads the match: the league table with both teams, the last matches of both teams, the first-half share
 *      (from the half team Over/Under odds) and the bookmaker's markets.
 *   2. Strength indices (real football): each team is rated against the TIER of its opponent (top, middle or
 *      lower third of the venue table), then corrected by its last 5 league games. vFootball keeps the indices
 *      from its Results list.
 *   3. P (pump) and D (tap) of both teams and the surge sizes S1 / S2 are solved by bisection from those indices.
 *   4. Model B on top: the pump changes with the score and for a few minutes after a goal (literature
 *      coefficients, unvalidated), and the surge sizes are scaled back so the mean goals per team per half stay
 *      those of Model A.
 *   5. 37,568 matches are played minute by minute. Both teams' goals are recorded together (and per half).
 *   6. The three locked markets (total goals, home team goals, away team goals; full game, normal lines) get their
 *      simulator percentage (Markets.java); every other market is dropped.
 *   7. Selection: of the markets whose odds fall in a chosen odds range, the one with the best simulator
 *      percentage is the pick (one pick per match). Equal percentage: the higher odds.
 *
 * A match that cannot be read, or whose record is too extreme to reproduce, gets no pick (and a reason).
 * Football.run(...) takes seconds: call it off the main thread.
 */
public final class Football {

  public static final class Pick {
    public boolean ok;           // true = a market was selected
    public String reason = "";   // why no pick, or a short text about the pick
    public String market = "";   // market name as in the match data
    public String side = "";     // selection label as in the match data (Over, Home, Home or Draw, Yes ...)
    public String line = "";     // "2.5", "1:0", "+0.5" or "" when the market has no line
    public double odds;
    public double pct;           // simulator percentage of the pick
    public int group;            // 0-based number of the chosen range the odds fall in
    public String home = "", away = "";
  }

  // ------------------------------------------------------------------ constants (spec v3, locked)

  private static final double Q = 0.20;          // surge chance per minute = Q * P
  private static final double TAU = 0.70;        // tap scale
  private static final int MIN = 90;
  private static final int HALF = 45;
  private static final int N = 37568;            // matches played for the final distribution
  private static final int CAL_N = 20000;        // calibration trials
  private static final double KAPPA = 10.0;      // minutes: how long the after-goal effect lasts

  /** Literature initialisation (spec v3, NOT fitted to this data): trailing 2+, trailing 1, leading 1, leading 2+, conceder, scorer. */
  private static final double[] RATIOS = {1.2124, 1.1011, 0.9082, 0.8248, 0.90, 1.00};

  // ------------------------------------------------------------------ random numbers

  static final class Rng {
    int a;
    Rng(long seed) { a = (int) seed; }
    /** Uniform in (0, 1). */
    double next() {
      a += 0x6D2B79F5;
      int t = (a ^ (a >>> 15)) * (1 | a);
      t = (t + ((t ^ (t >>> 7)) * (61 | t))) ^ t;
      return (((t ^ (t >>> 14)) & 0xFFFFFFFFL) + 0.5) / 4294967296.0;
    }
  }

  /** The same random numbers for every calibration step (common random numbers), made once. */
  private static final class Noise {
    final float[] u = new float[CAL_N * MIN];
    final float[] e = new float[CAL_N * MIN];
    Noise() {
      Rng r = new Rng(12345);
      for (int i = 0; i < u.length; i++) {
        u[i] = (float) r.next();
        e[i] = (float) -Math.log(r.next());
      }
    }
  }

  private static Noise noise;

  private static synchronized Noise noise() {
    if (noise == null) noise = new Noise();
    return noise;
  }

  // ------------------------------------------------------------------ one tank (Model A mechanics)

  /** Mean goals per half of ONE tank (pump P, tap D, surge sizes s1 / s2). firstOnly: the second half is not wanted. */
  static void tank(double p, double d, double s1, double s2, boolean firstOnly, double[] out) {
    Noise z = noise();
    final double pa = Math.min(1.0, Q * p);
    final double d1 = TAU * Q * s1 * d, d2 = TAU * Q * s2 * d;
    final int last = firstOnly ? HALF : MIN;
    double g1 = 0, g2 = 0;
    for (int i = 0; i < CAL_N; i++) {
      final int base = i * MIN;
      double level = 0;
      for (int m = 0; m < last; m++) {
        final boolean first = m < HALF;
        if (z.u[base + m] < pa) level += z.e[base + m] * (first ? s1 : s2);
        if (level >= 1) {
          double g = Math.floor(level);
          level -= g;
          if (first) g1 += g; else g2 += g;
        }
        double dr = first ? d1 : d2;
        level = level > dr ? level - dr : 0;
      }
    }
    out[0] = g1 / CAL_N;
    out[1] = g2 / CAL_N;
  }

  static double tankTotal(double p, double d, double s1, double s2) {
    double[] o = new double[2];
    tank(p, d, s1, s2, false, o);
    return o[0] + o[1];
  }

  interface Test { boolean high(double x); }

  static double bisect(double lo, double hi, Test tooHigh) {
    for (int i = 0; i < 16; i++) {
      double mid = (lo + hi) / 2;
      if (tooHigh.high(mid)) hi = mid; else lo = mid;
    }
    return (lo + hi) / 2;
  }

  /** What one tank needs from the strength indices: surge sizes, the pump (own attack) and the drain on it (the opponent's tap). */
  static final class Side { double s1, s2, pump, drain; boolean limit; }

  static Side setSide(final double goals, final double share1, final double attackIdx, final double defenceIdx) {
    final Side sd = new Side();
    final double[] o = new double[2];
    sd.s1 = bisect(0.001, 3, s -> { tank(1, 1, s, s, true, o); return o[0] > goals * share1; });
    final double s1 = sd.s1;
    sd.s2 = bisect(0.001, 3, s -> { tank(1, 1, s1, s, false, o); return o[1] > goals * (1 - share1); });
    final double s2 = sd.s2;
    sd.pump = bisect(0, 5, a -> tankTotal(a, 1, s1, s2) > goals * attackIdx);
    sd.drain = bisect(0, 8, d -> tankTotal(1, d, s1, s2) < goals / defenceIdx);
    sd.limit = sd.pump > 4.99 || sd.pump < 0.005 || sd.drain > 7.99 || sd.drain < 0.005;
    return sd;
  }

  // ------------------------------------------------------------------ the two-team simulation (Model A and Model B)

  /** Calibrated inputs of one team (spec v3 TeamParams). P = pump of this team's tank, D = tap it exerts on the OPPONENT's tank. */
  static final class TP {
    double p, d, s1, s2;
    TP(double p, double d, double s1, double s2) { this.p = p; this.d = d; this.s1 = s1; this.s2 = s2; }
    TP copy() { return new TP(p, d, s1, s2); }
  }

  /** Model B: pump multipliers by score state and by minutes since the last goal, for one team. */
  static final class Dyn {
    final double[] expBeta = new double[5];                 // state: trailing 2+, trailing 1, level, leading 1, leading 2+
    final double[][] ev = new double[4][MIN + 1];           // role (none, scorer, conceder, both) by minutes since the goal
    static Dyn of(double t2, double t1, double l1, double l2, double conceder, double scorer) {
      Dyn dy = new Dyn();
      double[] beta = {t2, t1, 0.0, l1, l2};
      for (int i = 0; i < 5; i++) dy.expBeta[i] = Math.exp(beta[i]);
      double[] gamma = {0.0, scorer, conceder, 0.0};
      for (int r = 0; r < 4; r++) {
        for (int dt = 0; dt <= MIN; dt++) dy.ev[r][dt] = Math.exp(gamma[r] * Math.exp(-dt / KAPPA));
      }
      return dy;
    }
  }

  /**
   * Plays n matches. dh / da null = Model A. means[team][half] = mean goals. The arrays (length n) are filled
   * with full-time and first-half goals when they are not null.
   */
  static void joint(TP h, TP a, Dyn dh, Dyn da, int n, long seed, double[][] means,
                    int[] outH, int[] outA, int[] outH1, int[] outA1) {
    Rng r = new Rng(seed);
    double[][] sum = new double[2][2];
    final double hp0 = h.p, ap0 = a.p;
    final double hOut1 = TAU * Q * h.s1 * a.d, hOut2 = TAU * Q * h.s2 * a.d;   // home tank <- away tap
    final double aOut1 = TAU * Q * a.s1 * h.d, aOut2 = TAU * Q * a.s2 * h.d;   // away tank <- home tap
    for (int i = 0; i < n; i++) {
      double lh = 0, la = 0;
      int gh = 0, ga = 0, gh1 = 0, ga1 = 0, last = 0, roleH = 0, roleA = 0;
      for (int m = 1; m <= MIN; m++) {
        final boolean first = m <= HALF;
        double ph = hp0, pa = ap0;
        if (dh != null) {
          int diff = gh - ga;
          int sh = Math.max(-2, Math.min(2, diff)) + 2;
          int sa = Math.max(-2, Math.min(2, -diff)) + 2;
          double mh = dh.expBeta[sh], ma = da.expBeta[sa];
          if (last > 0) {
            int dt = m - last;
            mh *= dh.ev[roleH][dt];
            ma *= da.ev[roleA][dt];
          }
          ph = hp0 * mh;
          pa = ap0 * ma;
        }
        double u1 = r.next(), u2 = r.next(), u3 = r.next(), u4 = r.next();
        if (u1 < Math.min(1.0, Q * ph)) lh += -Math.log(u2) * (first ? h.s1 : h.s2);
        if (u3 < Math.min(1.0, Q * pa)) la += -Math.log(u4) * (first ? a.s1 : a.s2);
        int gH = 0, gA = 0;
        if (lh >= 1) { gH = (int) Math.floor(lh); lh -= gH; }
        if (la >= 1) { gA = (int) Math.floor(la); la -= gA; }
        double oh = first ? hOut1 : hOut2, oa = first ? aOut1 : aOut2;
        lh = lh > oh ? lh - oh : 0;
        la = la > oa ? la - oa : 0;
        if (gH > 0 || gA > 0) {
          gh += gH;
          ga += gA;
          if (first) { gh1 += gH; ga1 += gA; }
          last = m;
          if (gH > 0 && gA > 0) { roleH = 3; roleA = 3; }
          else if (gH > 0) { roleH = 1; roleA = 2; }
          else { roleA = 1; roleH = 2; }
        }
      }
      sum[0][0] += gh1;
      sum[0][1] += gh - gh1;
      sum[1][0] += ga1;
      sum[1][1] += ga - ga1;
      if (outH != null) { outH[i] = gh; outA[i] = ga; outH1[i] = gh1; outA1[i] = ga1; }
    }
    for (int t = 0; t < 2; t++) for (int k = 0; k < 2; k++) means[t][k] = sum[t][k] / n;
  }

  /** Target goal-rate ratios -> log multipliers on this team's pump, by bisection (as in the reference, _ratio_to_logs). Null: out of range. */
  static Dyn resolveDyn(TP tp, double dOpp) {
    final double base = tankTotal(tp.p, dOpp, tp.s1, tp.s2);
    final double rLo = tankTotal(tp.p * Math.exp(-1.5), dOpp, tp.s1, tp.s2) / base;
    final double rHi = tankTotal(tp.p * Math.exp(1.5), dOpp, tp.s1, tp.s2) / base;
    for (double t : RATIOS) if (t < rLo || t > rHi) return null;
    double[] lo = new double[RATIOS.length], hi = new double[RATIOS.length];
    for (int k = 0; k < lo.length; k++) { lo[k] = -1.5; hi[k] = 1.5; }
    for (int it = 0; it < 18; it++) {
      for (int k = 0; k < lo.length; k++) {
        double mid = 0.5 * (lo[k] + hi[k]);
        double ratio = tankTotal(tp.p * Math.exp(mid), dOpp, tp.s1, tp.s2) / base;
        if (ratio < RATIOS[k]) lo[k] = mid; else hi[k] = mid;
      }
    }
    double[] v = new double[lo.length];
    for (int k = 0; k < v.length; k++) v[k] = 0.5 * (lo[k] + hi[k]);
    return Dyn.of(v[0], v[1], v[2], v[3], v[4], v[5]);
  }

  /**
   * Model B keeps Model A's mean goals per team per half: the surge sizes are scaled (power 0.8, as in the reference)
   * until they match. When a step makes the match worse the best sizes so far are put back and the step is halved,
   * so a very steep record cannot run away. Returns the largest relative error left (the sizes of the best step are kept).
   */
  static double recalibrate(TP h, TP a, Dyn dh, Dyn da) {
    double[][] target = new double[2][2];
    joint(h, a, null, null, CAL_N, 303, target, null, null, null, null);
    double[][] cur = new double[2][2];
    double[][] bestCur = new double[2][2];
    double[] best = {h.s1, h.s2, a.s1, a.s2};
    double bestErr = Double.MAX_VALUE;
    double power = 0.8;
    for (int it = 0; it <= 15; it++) {
      joint(h, a, dh, da, CAL_N, 303, cur, null, null, null, null);
      double err = 0;
      for (int t = 0; t < 2; t++) for (int k = 0; k < 2; k++) {
        err = Math.max(err, Math.abs(cur[t][k] / Math.max(target[t][k], 1e-12) - 1.0));
      }
      if (Double.isNaN(err)) err = Double.MAX_VALUE;
      if (err < bestErr) {
        bestErr = err;
        best = new double[] {h.s1, h.s2, a.s1, a.s2};
        for (int t = 0; t < 2; t++) for (int k = 0; k < 2; k++) bestCur[t][k] = cur[t][k];
      } else {                                  // worse: back to the best sizes, smaller step
        power *= 0.5;
        h.s1 = best[0]; h.s2 = best[1]; a.s1 = best[2]; a.s2 = best[3];
      }
      if (bestErr < 0.005) break;
      h.s1 *= Math.pow(target[0][0] / Math.max(bestCur[0][0], 1e-12), power);
      h.s2 *= Math.pow(target[0][1] / Math.max(bestCur[0][1], 1e-12), power);
      a.s1 *= Math.pow(target[1][0] / Math.max(bestCur[1][0], 1e-12), power);
      a.s2 *= Math.pow(target[1][1] / Math.max(bestCur[1][1], 1e-12), power);
    }
    h.s1 = best[0]; h.s2 = best[1]; a.s1 = best[2]; a.s2 = best[3];
    return bestErr;
  }

  // ------------------------------------------------------------------ input

  static final class Cfg {
    double homeGoals, homeShare, homeAttack, homeDefence;     // homeDefence = the AWAY team's defence (drain on the home tank)
    double awayGoals, awayShare, awayAttack, awayDefence;     // awayDefence = the HOME team's defence (drain on the away tank)
  }

  /** What the simulator needs from one match. */
  static final class In {
    Cfg cfg;
    String home = "", away = "";
    JSONArray markets;
    String notes = "";
    final List<String> missing = new ArrayList<>();
  }

  static double under(double over, double under) { return (1 / under) / (1 / over + 1 / under); }

  /** Expected goals that make P(goals <= k) equal the margin-free Under probability. Line must end in .5. */
  static double rate(final double line, double over, double underOdds) {
    final double target = under(over, underOdds);
    final int k = (int) Math.floor(line);
    return bisect(0, 20, x -> {
      double t = Math.exp(-x), c = t;
      for (int i = 1; i <= k; i++) { t *= x / i; c += t; }
      return c < target;
    });
  }

  private static boolean halfLine(double line) { return Math.abs(line - Math.floor(line) - 0.5) < 1e-9; }

  /** The market's values by name (case-insensitive). needComplete: real football export only. */
  private static JSONObject market(JSONArray markets, String name, boolean needComplete) {
    if (markets == null) return null;
    for (int i = 0; i < markets.length(); i++) {
      JSONObject m = markets.optJSONObject(i);
      if (m == null) continue;
      if (!name.equalsIgnoreCase(m.optString("marketName"))) continue;
      if (needComplete && !"complete".equals(m.optString("status"))) continue;
      JSONObject v = m.optJSONObject("values");
      if (v != null) return v;
    }
    return null;
  }

  /** Line (as double) closest to a 50% margin-free Over, with its Over and Under odds: {line, over, under}. */
  private static double[] bestLine(JSONObject values) {
    if (values == null) return null;
    double[] best = null;
    double bestGap = 1e9;
    Iterator<String> it = values.keys();
    while (it.hasNext()) {
      String key = it.next();
      JSONObject p = values.optJSONObject(key);
      if (p == null) continue;
      double o = p.optDouble("Over"), u = p.optDouble("Under");
      if (!(o > 1) || !(u > 1)) continue;
      double line;
      try { line = Double.parseDouble(key); } catch (NumberFormatException e) { continue; }
      double gap = Math.abs(under(o, u) - 0.5);
      if (gap < bestGap) { bestGap = gap; best = new double[] {line, o, u}; }
    }
    return best;
  }

  // ---- real football ----------------------------------------------------------------------

  private static JSONObject feed(JSONObject stats, String prefix) {
    if (stats == null) return null;
    Iterator<String> it = stats.keys();
    while (it.hasNext()) {
      String k = it.next();
      if (!k.startsWith(prefix)) continue;
      JSONArray a = stats.optJSONArray(k);
      JSONObject first = a == null ? null : a.optJSONObject(0);
      return first == null ? null : first.optJSONObject("data");
    }
    return null;
  }

  /** One feed by its exact key (for example stats_team_lastx/1381070). */
  private static JSONObject feedKey(JSONObject stats, String key) {
    if (stats == null) return null;
    JSONArray a = stats.optJSONArray(key);
    JSONObject first = a == null ? null : a.optJSONObject(0);
    return first == null ? null : first.optJSONObject("data");
  }

  private static List<JSONObject> list(Object o) {
    List<JSONObject> out = new ArrayList<>();
    if (o instanceof JSONArray) {
      JSONArray a = (JSONArray) o;
      for (int i = 0; i < a.length(); i++) { JSONObject j = a.optJSONObject(i); if (j != null) out.add(j); }
    } else if (o instanceof JSONObject) {
      JSONObject j = (JSONObject) o;
      Iterator<String> it = j.keys();
      while (it.hasNext()) { JSONObject x = j.optJSONObject(it.next()); if (x != null) out.add(x); }
    }
    return out;
  }

  /** The table row of a team: by id when it is known, otherwise by the team name inside the match's team name. Null unless exactly one. */
  private static JSONObject findRow(List<JSONObject> rows, String uid, String name) {
    List<JSONObject> hit = new ArrayList<>();
    for (JSONObject r : rows) {
      JSONObject team = r.optJSONObject("team");
      if (team == null) continue;
      if (uid.length() > 0) {
        if (uid.equals(team.optString("uid"))) hit.add(r);
      } else {
        String tn = team.optString("name").toLowerCase(Locale.ROOT);
        String mn = team.optString("mediumname").toLowerCase(Locale.ROOT);
        String full = (" " + name + " ").toLowerCase(Locale.ROOT);
        if ((tn.length() > 0 && full.contains(" " + tn + " ")) || (mn.length() > 0 && full.contains(" " + mn + " "))) hit.add(r);
      }
    }
    return hit.size() == 1 ? hit.get(0) : null;
  }

  /** One league table row. Index 0 = home venue, 1 = away venue. */
  static final class Row {
    String uid = "", name = "";
    final double[] gp = new double[2], gf = new double[2], ga = new double[2];
    final int[] pos = new int[2];
    final int[] tier = new int[2];       // 0 top third, 1 middle third, 2 lower third of that venue's table
  }

  /** The league table with the tier averages. */
  static final class Table {
    final List<Row> rows = new ArrayList<>();
    final Map<String, Row> byUid = new HashMap<>();
    final double[][] avgS = new double[3][2], avgC = new double[3][2];    // goals scored / conceded per game, by tier and venue
    final double[] lgS = new double[2], lgC = new double[2];              // the whole league, by venue
    long seasonId;
  }

  private static final String[] TIER = {"top", "middle", "lower"};

  /** Null when the table cannot give tiers (reason in why[0]). */
  static Table buildTable(JSONObject tableJson, List<JSONObject> rowJson, String[] why) {
    Table t = new Table();
    t.seasonId = tableJson.optLong("seasonid", 0);
    for (JSONObject r : rowJson) {
      JSONObject team = r.optJSONObject("team");
      if (team == null) continue;
      Row w = new Row();
      w.uid = team.optString("uid");
      w.name = team.optString("name");
      w.gp[0] = r.optDouble("home", 0); w.gp[1] = r.optDouble("away", 0);
      w.gf[0] = r.optDouble("goalsForHome", 0); w.gf[1] = r.optDouble("goalsForAway", 0);
      w.ga[0] = r.optDouble("goalsAgainstHome", 0); w.ga[1] = r.optDouble("goalsAgainstAway", 0);
      w.pos[0] = r.optInt("posHome", 0); w.pos[1] = r.optInt("posAway", 0);
      t.rows.add(w);
      if (w.uid.length() > 0) t.byUid.put(w.uid, w);
    }
    int n = t.rows.size();
    if (n < 6) { why[0] = "league table has only " + n + " teams"; return null; }
    for (Row w : t.rows) {
      for (int v = 0; v < 2; v++) {
        if (w.pos[v] < 1 || w.pos[v] > n) { why[0] = "league table has no home/away positions"; return null; }
        w.tier[v] = Math.min(2, (w.pos[v] - 1) * 3 / n);
      }
    }
    double[][] gp = new double[3][2], gf = new double[3][2], ga = new double[3][2];
    for (Row w : t.rows) {
      for (int v = 0; v < 2; v++) {
        gp[w.tier[v]][v] += w.gp[v];
        gf[w.tier[v]][v] += w.gf[v];
        ga[w.tier[v]][v] += w.ga[v];
        t.lgS[v] += w.gf[v];
        t.lgC[v] += w.ga[v];
      }
    }
    for (int v = 0; v < 2; v++) {
      double games = gp[0][v] + gp[1][v] + gp[2][v];
      if (!(games > 0) || !(t.lgS[v] > 0) || !(t.lgC[v] > 0)) { why[0] = "league table has no goals"; return null; }
      t.lgS[v] /= games;
      t.lgC[v] /= games;
      for (int k = 0; k < 3; k++) {
        t.avgS[k][v] = gp[k][v] > 0 ? gf[k][v] / gp[k][v] : t.lgS[v];
        t.avgC[k][v] = gp[k][v] > 0 ? ga[k][v] / gp[k][v] : t.lgC[v];
      }
    }
    return t;
  }

  /** One league game of a team (newest first in the list). */
  static final class Game {
    boolean home;            // the team played at home
    double sc, co;           // goals scored and conceded by the team
    String opp = "";         // the opponent's uid
    long uts;
  }

  /** League games (same season as the table) from the last-matches feeds of a team, newest first. */
  static List<Game> games(JSONObject stats, String uid, long seasonId) {
    List<Game> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (String key : new String[] {"stats_team_lastx/" + uid, "stats_team_lastxextended/" + uid}) {
      JSONObject d = feedKey(stats, key);
      if (d == null) continue;
      for (JSONObject mm : list(d.opt("matches"))) {
        if (mm.optBoolean("canceled") || mm.optBoolean("postponed") || mm.optBoolean("walkover")
            || mm.optBoolean("retired") || mm.optBoolean("disqualified")) continue;
        if (mm.optLong("_seasonid", -1) != seasonId) continue;
        if (!seen.add(mm.optString("_id"))) continue;
        JSONObject periods = mm.optJSONObject("periods");
        JSONObject ft = periods == null ? null : periods.optJSONObject("ft");
        if (ft == null) ft = mm.optJSONObject("result");
        if (ft == null) continue;
        double hg = ft.optDouble("home", Double.NaN), ag = ft.optDouble("away", Double.NaN);
        if (Double.isNaN(hg) || Double.isNaN(ag)) continue;
        JSONObject teams = mm.optJSONObject("teams");
        if (teams == null || teams.optJSONObject("home") == null || teams.optJSONObject("away") == null) continue;
        String hu = teams.optJSONObject("home").optString("uid"), au = teams.optJSONObject("away").optString("uid");
        Game g = new Game();
        if (hu.equals(uid)) { g.home = true; g.sc = hg; g.co = ag; g.opp = au; }
        else if (au.equals(uid)) { g.home = false; g.sc = ag; g.co = hg; g.opp = hu; }
        else continue;
        JSONObject tm = mm.optJSONObject("time");
        g.uts = tm == null ? 0 : tm.optLong("uts", 0);
        out.add(g);
      }
    }
    Collections.sort(out, new Comparator<Game>() {
      @Override public int compare(Game x, Game y) { return Long.compare(y.uts, x.uts); }
    });
    return out;
  }

  /** {goals, expected goals, games} over a range of games, optionally only one venue and one opponent tier. attack: goals scored. */
  private static double[] sums(List<Game> gs, int from, int to, Table t, int venue, int tier, boolean attack) {
    double num = 0, den = 0, n = 0;
    for (int i = from; i < to && i < gs.size(); i++) {
      Game g = gs.get(i);
      int gv = g.home ? 0 : 1;
      if (venue >= 0 && gv != venue) continue;
      int vo = 1 - gv;
      Row o = t.byUid.get(g.opp);
      if (tier >= 0 && (o == null || o.tier[vo] != tier)) continue;
      double exp;
      if (o != null) exp = attack ? t.avgC[o.tier[vo]][vo] : t.avgS[o.tier[vo]][vo];
      else exp = attack ? t.lgC[vo] : t.lgS[vo];
      num += attack ? g.sc : g.co;
      den += exp;
      n++;
    }
    return new double[] {num, den, n};
  }

  private static double ratio(double[] s) { return s[0] > 0 && s[1] > 0 ? s[0] / s[1] : Double.NaN; }

  /** Attack index (goals scored over what the opponents' tiers concede) and defence index (what they score over goals conceded). */
  static final class Idx { double att, def; double cellGames; boolean fallback; }

  /**
   * One team's indices for this match, from its league games (home and away, newest first).
   * Each game is measured against what the opponent's TIER concedes (attack) or scores (defence) at the opponent's
   * venue, so the opposition level and the home / away effect are already inside the ratio.
   * Weights: every game counts once; a game against a team of the tier we face now counts one more; a game in the
   * last 5 counts one more (so a game can weigh 1, 2 or 3). This is the tier and last-5 form in one pooled ratio:
   * multiplying a tier ratio by a last-5 ratio on 3 to 6 games each gave values far outside anything the bookmaker saw.
   * Null (reason in why[0]) when the team has scored or conceded no goals at all in its league games.
   */
  static Idx index(List<Game> gs, Table t, int oppTier, String who, String[] why) {
    Idx x = new Idx();
    double sA = 0, eA = 0, sC = 0, eC = 0;
    for (int i = 0; i < gs.size(); i++) {
      Game g = gs.get(i);
      int vo = g.home ? 1 : 0;
      Row o = t.byUid.get(g.opp);
      boolean same = o != null && o.tier[vo] == oppTier;
      double w = 1 + (same ? 1 : 0) + (i < 5 ? 1 : 0);
      double ea = o != null && !Double.isNaN(t.avgC[o.tier[vo]][vo]) ? t.avgC[o.tier[vo]][vo] : t.lgC[vo];
      double ec = o != null && !Double.isNaN(t.avgS[o.tier[vo]][vo]) ? t.avgS[o.tier[vo]][vo] : t.lgS[vo];
      sA += w * g.sc; eA += w * ea;
      sC += w * g.co; eC += w * ec;
      if (same) x.cellGames++;
    }
    if (!(sA > 0) || !(eA > 0)) { why[0] = who + " scored no goals in the league games (attack cannot be measured)"; return null; }
    if (!(sC > 0) || !(eC > 0)) { why[0] = who + " conceded no goals in the league games (defence cannot be measured)"; return null; }
    x.att = sA / eA;
    x.def = eC / sC;
    return x;
  }

  static In readReal(JSONObject m) {
    In in = new In();
    JSONObject st = m.optJSONObject("stats");
    JSONObject S = st != null && st.optJSONObject("stats") != null ? st.optJSONObject("stats") : st;
    JSONObject mt = m.optJSONObject("match");
    in.home = mt == null ? "" : mt.optString("homeTeam");
    in.away = mt == null ? "" : mt.optString("awayTeam");
    in.markets = m.optJSONArray("markets");

    JSONObject info = feed(S, "match_info/");
    JSONObject teams = null;
    if (info != null && info.optJSONObject("match") != null) teams = info.optJSONObject("match").optJSONObject("teams");
    String hid = teams != null && teams.optJSONObject("home") != null ? teams.optJSONObject("home").optString("uid") : "";
    String aid = teams != null && teams.optJSONObject("away") != null ? teams.optJSONObject("away").optString("uid") : "";

    // the league table that holds both teams (by id, or by name when the match has no match_info)
    JSONObject tb = feed(S, "stats_season_tables/");
    Table table = null;
    String[] why = new String[1];
    if (tb != null) {
      for (JSONObject t : list(tb.opt("tables"))) {
        List<JSONObject> rows = list(t.opt("tablerows"));
        JSONObject h = findRow(rows, hid, in.home), a = findRow(rows, aid, in.away);
        if (h == null || a == null) continue;
        hid = h.optJSONObject("team").optString("uid");
        aid = a.optJSONObject("team").optString("uid");
        table = buildTable(t, rows, why);
        break;
      }
    }
    if (table == null) { in.missing.add(why[0] != null ? why[0] : "league table with both teams"); return in; }
    Row hr = table.byUid.get(hid), ar = table.byUid.get(aid);
    if (hr == null || ar == null) { in.missing.add("both teams in the league table"); return in; }
    if (hid.length() == 0 || aid.length() == 0) { in.missing.add("team ids"); return in; }

    // last matches of both teams
    List<Game> hg = games(S, hid, table.seasonId), ag = games(S, aid, table.seasonId);
    if (hg.size() < 5) in.missing.add(in.home + " has " + hg.size() + " league games in Last matches (needs 5)");
    if (ag.size() < 5) in.missing.add(in.away + " has " + ag.size() + " league games in Last matches (needs 5)");
    if (!in.missing.isEmpty()) return in;

    // first-half share from the half team over/under odds
    JSONArray markets = in.markets;
    String[][] halves = {{"h1", "1st half - home team over/under"}, {"h2", "2nd half - home team over/under"},
                         {"a1", "1st half - away team over/under"}, {"a2", "2nd half - away team over/under"}};
    Map<String, Double> lam = new HashMap<>();
    for (String[] hv : halves) {
      double[] b = bestLine(market(markets, hv[1], true));
      if (b == null) { in.missing.add(hv[1]); continue; }
      if (!halfLine(b[0])) { in.missing.add(hv[1] + " (line not ending in .5)"); continue; }
      lam.put(hv[0], rate(b[0], b[1], b[2]));
    }
    if (!in.missing.isEmpty()) return in;
    double shareH = lam.get("h1") / (lam.get("h1") + lam.get("h2"));
    double shareA = lam.get("a1") / (lam.get("a1") + lam.get("a2"));
    if (Double.isNaN(shareH) || Double.isNaN(shareA) || shareH <= 0 || shareH >= 1 || shareA <= 0 || shareA >= 1) {
      in.missing.add("first-half share");
      return in;
    }

    // strength indices: against the opponent's tier, then the last 5
    int th = hr.tier[0], ta = ar.tier[1];
    Idx hi = index(hg, table, ta, in.home, why);
    if (hi == null) { in.missing.add(why[0]); return in; }
    Idx ai = index(ag, table, th, in.away, why);
    if (ai == null) { in.missing.add(why[0]); return in; }
    Cfg c = new Cfg();
    c.homeGoals = table.lgS[0]; c.homeShare = shareH; c.homeAttack = hi.att; c.homeDefence = ai.def;
    c.awayGoals = table.lgS[1]; c.awayShare = shareA; c.awayAttack = ai.att; c.awayDefence = hi.def;
    in.cfg = c;
    in.notes = String.format(Locale.US, "tiers %s v %s, cells %d/%d games%s", TIER[th], TIER[ta],
        (int) hi.cellGames, (int) ai.cellGames, hi.fallback || ai.fallback ? " (fallback used)" : "");
    return in;
  }

  // ---- vFootball -------------------------------------------------------------------------

  static In readVirtual(JSONObject m) {
    In in = new In();
    in.home = m.optString("homeTeam");
    in.away = m.optString("awayTeam");
    JSONArray markets = m.optJSONArray("markets");
    in.markets = markets;

    // Results list of the last 24 hours that holds both teams.
    JSONArray results = null;
    JSONArray net = m.optJSONArray("net");
    if (net != null) {
      for (int i = 0; i < net.length() && results == null; i++) {
        JSONObject n = net.optJSONObject(i);
        if (n == null || !n.optString("phase").startsWith("leagueInfo:Results")) continue;
        JSONObject d = n.optJSONObject("data");
        JSONObject dd = d == null ? null : d.optJSONObject("data");
        JSONArray rs = dd == null ? null : dd.optJSONArray("results");
        if (rs == null) continue;
        boolean h = false, a = false;
        for (int j = 0; j < rs.length(); j++) {
          JSONObject r = rs.optJSONObject(j);
          if (r == null) continue;
          if (in.home.equals(r.optString("homeTeamName")) || in.home.equals(r.optString("awayTeamName"))) h = true;
          if (in.away.equals(r.optString("homeTeamName")) || in.away.equals(r.optString("awayTeamName"))) a = true;
        }
        if (h && a) results = rs;
      }
    }
    double lm = 0, lh = 0, la = 0, hp = 0, hs = 0, hc = 0, ap = 0, as = 0, ac = 0;
    if (results == null) {
      in.missing.add("Results list with both teams");
    } else {
      for (int j = 0; j < results.length(); j++) {
        JSONObject r = results.optJSONObject(j);
        if (r == null) continue;
        double hgl = r.optDouble("homeScore"), agl = r.optDouble("awayScore");
        if (Double.isNaN(hgl) || Double.isNaN(agl)) continue;
        lm++; lh += hgl; la += agl;
        if (in.home.equals(r.optString("homeTeamName"))) { hp++; hs += hgl; hc += agl; }
        if (in.away.equals(r.optString("awayTeamName"))) { ap++; as += agl; ac += hgl; }
      }
    }

    // One first-half share for both teams: first-half match total against the full-match total.
    double[] full = bestLine(market(markets, "o/u", false));
    double[] half = bestLine(market(markets, "1st half - over/under", false));
    double share = Double.NaN;
    if (full == null) in.missing.add("o/u");
    else if (half == null) in.missing.add("1st half - over/under");
    else if (!halfLine(full[0]) || !halfLine(half[0])) in.missing.add("total line not ending in .5");
    else share = rate(half[0], half[1], half[2]) / rate(full[0], full[1], full[2]);

    if (!in.missing.isEmpty()) return in;
    if (!(lm > 0) || !(hp > 0) || !(ap > 0)) { in.missing.add("games played at the venue"); return in; }
    if (hc == 0) { in.missing.add(in.home + " conceded no goals at home (defence cannot be measured)"); return in; }
    if (ac == 0) { in.missing.add(in.away + " conceded no goals away (defence cannot be measured)"); return in; }
    if (!(lh > 0) || !(la > 0)) { in.missing.add("league goals"); return in; }
    if (Double.isNaN(share) || share <= 0 || share >= 1) { in.missing.add("first-half share"); return in; }
    double gh = lh / lm, ga = la / lm;
    Cfg c = new Cfg();
    c.homeGoals = gh; c.homeShare = share; c.homeAttack = (hs / hp) / gh; c.homeDefence = gh / (ac / ap);
    c.awayGoals = ga; c.awayShare = share; c.awayAttack = (as / ap) / ga; c.awayDefence = ga / (hc / hp);
    in.cfg = c;
    if (hp < 6 || ap < 6) in.notes = "fewer than 6 venue games";
    return in;
  }

  // ------------------------------------------------------------------ one match, start to finish

  /** The simulator's answer for a match: every rateable candidate with its wins, or why there is none. */
  static final class Result {
    String blocked = "";                 // non-empty: no simulation or no result
    String notes = "";
    List<Markets.Cand> cands = new ArrayList<>();
    double recalErr;
    double[] means = new double[4];      // home 1H, home 2H, away 1H, away 2H (after Model B)
    TP home, away;
    long runs = N;
  }

  static Result analyse(In in, long seed) throws Exception {
    Result res = new Result();
    res.notes = in.notes;
    if (in.cfg == null) {
      StringBuilder b = new StringBuilder("No simulation. Missing: ");
      for (int i = 0; i < in.missing.size(); i++) b.append(i > 0 ? ", " : "").append(in.missing.get(i));
      res.blocked = b.toString();
      return res;
    }
    final Cfg cfg = in.cfg;
    // Model A inputs: both tanks are set in two threads (they do not depend on each other)
    final Side[] sides = new Side[2];
    final Throwable[] err = new Throwable[1];
    Thread t1 = new Thread(() -> {
      try { sides[0] = setSide(cfg.homeGoals, cfg.homeShare, cfg.homeAttack, cfg.homeDefence); }
      catch (Throwable e) { err[0] = e; }
    });
    t1.start();
    try { sides[1] = setSide(cfg.awayGoals, cfg.awayShare, cfg.awayAttack, cfg.awayDefence); }
    catch (Throwable e) { err[0] = e; }
    t1.join();
    if (err[0] != null) throw new Exception(String.valueOf(err[0]));
    Side sh = sides[0], sa = sides[1];
    if (sh.limit || sa.limit) {
      res.blocked = "Blocked: a record is too extreme to reproduce (pump or tap at its limit).";
      return res;
    }
    // v3 TeamParams: P = own pump, D = the tap this team exerts on the OPPONENT's tank (= the drain solved on the other tank)
    final TP home = new TP(sh.pump, sa.drain, sh.s1, sh.s2);
    final TP away = new TP(sa.pump, sh.drain, sa.s1, sa.s2);
    // Model B dynamics per team (two threads)
    final Dyn[] dyn = new Dyn[2];
    Thread t2 = new Thread(() -> {
      try { dyn[0] = resolveDyn(home, away.d); } catch (Throwable e) { err[0] = e; }
    });
    t2.start();
    try { dyn[1] = resolveDyn(away, home.d); } catch (Throwable e) { err[0] = e; }
    t2.join();
    if (err[0] != null) throw new Exception(String.valueOf(err[0]));
    if (dyn[0] == null || dyn[1] == null) {
      res.blocked = "Blocked: the after-goal coefficients cannot be solved for this record.";
      return res;
    }
    res.recalErr = recalibrate(home, away, dyn[0], dyn[1]);
    if (!(res.recalErr < 0.10)) {
      res.blocked = String.format(Locale.US, "Blocked: Model B could not keep the mean goals (error %.0f%%).", res.recalErr * 100);
      return res;
    }
    res.home = home;
    res.away = away;
    // the final distribution
    int[] H = new int[N], A = new int[N], H1 = new int[N], A1 = new int[N];
    double[][] means = new double[2][2];
    joint(home, away, dyn[0], dyn[1], N, seed, means, H, A, H1, A1);
    res.means = new double[] {means[0][0], means[0][1], means[1][0], means[1][1]};
    Markets.Hist ft = new Markets.Hist(), h1 = new Markets.Hist(), h2 = new Markets.Hist();
    for (int i = 0; i < N; i++) {
      ft.add(H[i], A[i]);
      h1.add(H1[i], A1[i]);
      h2.add(H[i] - H1[i], A[i] - A1[i]);
    }
    res.cands = Markets.candidates(in.markets, ft, h1, h2);
    return res;
  }

  // ------------------------------------------------------------------ selection

  /** Number of the first chosen range that holds the odds, or -1. Ranges are lo, hi, lo, hi ... */
  static int groupOf(double odds, double[] ranges) {
    for (int i = 0; i + 1 < ranges.length; i += 2) {
      if (odds >= ranges[i] - 1e-9 && odds <= ranges[i + 1] + 1e-9) return i / 2;
    }
    return -1;
  }

  /** In the chosen ranges, the candidate with the best simulator percentage; equal percentage: the higher odds. */
  static Markets.Cand best(List<Markets.Cand> cands, double[] ranges, long runs) {
    Markets.Cand top = null;
    for (Markets.Cand c : cands) {
      if (groupOf(c.odds, ranges) < 0) continue;
      long dn = runs - c.voids;
      if (dn <= 0) continue;
      if (top == null) { top = c; continue; }
      long dt = runs - top.voids;
      long lhs = c.wins * dt, rhs = top.wins * dn;     // c.wins / dn  against  top.wins / dt
      if (lhs > rhs || (lhs == rhs && c.odds > top.odds)) top = c;
    }
    return top;
  }

  public static Pick run(JSONObject match, boolean vfootball, double[] ranges, long seed) {
    Pick p = new Pick();
    try {
      In in = vfootball ? readVirtual(match) : readReal(match);
      p.home = in.home;
      p.away = in.away;
      if (ranges == null || ranges.length < 2) { p.reason = "No odds range chosen."; return p; }
      Result res = analyse(in, seed);
      if (res.blocked.length() > 0) { p.reason = res.blocked; return p; }
      Markets.Cand c = best(res.cands, ranges, res.runs);
      if (c == null) {
        p.reason = "No market of the bookmaker in the chosen ranges (" + res.cands.size() + " rated).";
        return p;
      }
      p.ok = true;
      p.market = c.market;
      p.side = c.label;
      p.line = c.line;
      p.odds = c.odds;
      p.pct = 100.0 * c.wins / (double) (res.runs - c.voids);
      p.group = groupOf(c.odds, ranges);
      p.reason = String.format(Locale.US, "%s %s %s @%.2f, simulator %.1f%%%s", c.market, c.label, c.line, c.odds, p.pct,
          res.notes.length() > 0 ? " (" + res.notes + ")" : "");
      return p;
    } catch (Throwable e) {
      p.reason = "Error: " + e;
      return p;
    }
  }
}
