package com.babayaga.scrapetest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Basketball simulator: minute-by-minute water tank, 37,568 games, as in
 * Basketball_Prediction_Simulator_Full_Spec.md.
 *
 * Rates: last-five stat rate first (pump and tap on regulation points), the odds rate only when the
 * stats are not complete. Never mixed. Half split: stat shares, then odds Source 1, 2, 3.
 *
 * Final pick (total points, home team points, away team points): the row with the highest simulator %, among rows whose
 * bookmaker odds are 1.39 to 1.47 (default) or inside the ranges the user chose.
 *
 * Basketball.run(...) takes well under a second: call it off the main thread anyway.
 */
public final class Basketball {

  public static final class Pick {
    public boolean ok;
    public String reason = "";
    public String market;       // market name as it appears in the match data
    public String side;         // "Over" or "Under"
    public String line;         // e.g. "133.5"
    public double odds;
    public double pct;          // simulator %
    public double expHome = Double.NaN, expAway = Double.NaN;
    public String rateSource = "";
    public String home = "", away = "";
    public final List<String> flags = new ArrayList<>();
  }

  public static final double MIN_ODDS = 1.39, MAX_ODDS = 1.47;
  static final int N = 37568;

  // ------------------------------------------------------------------ random numbers

  static final class Rng {
    int a;
    Rng(long seed) { a = (int) seed; }
    int bits() {
      a += 0x6D2B79F5;
      int t = (a ^ (a >>> 15)) * (1 | a);
      t = (t + ((t ^ (t >>> 7)) * (61 | t))) ^ t;
      return t ^ (t >>> 14);
    }
    /** U = (k + 0.5) / 2^53 with k a random 53-bit integer: never 0 or 1. */
    double u() {
      long hi = (bits() & 0xFFFFFFFFL) >>> 5;     // 27 bits
      long lo = (bits() & 0xFFFFFFFFL) >>> 6;     // 26 bits
      return ((hi * 67108864L + lo) + 0.5) / 9007199254740992.0;
    }
  }

  // ------------------------------------------------------------------ Poisson helpers

  private static double[] lnFact = new double[2];
  private static synchronized double lnf(int i) {
    if (i >= lnFact.length) {
      double[] n = new double[Math.max(i + 1, lnFact.length * 2)];
      System.arraycopy(lnFact, 0, n, 0, lnFact.length);
      for (int j = Math.max(2, lnFact.length); j < n.length; j++) n[j] = n[j - 1] + Math.log(j);
      lnFact = n;
    }
    return lnFact[i];
  }

  private static double lnPmf(int i, double lam) { return -lam + i * Math.log(lam) - lnf(i); }

  /** P(X <= k) for X ~ Poisson(lam), summed in log space. */
  static double cdf(int k, double lam) {
    if (k < 0) return 0;
    if (!(lam > 0)) return 1;
    double max = Double.NEGATIVE_INFINITY;
    double[] t = new double[k + 1];
    for (int i = 0; i <= k; i++) { t[i] = lnPmf(i, lam); if (t[i] > max) max = t[i]; }
    double s = 0;
    for (int i = 0; i <= k; i++) s += Math.exp(t[i] - max);
    return Math.min(1, Math.exp(max) * s);
  }

  static double pUnder(double over, double under) { return (1 / under) / (1 / over + 1 / under); }

  /** Expected points with P(points <= k) = margin-free Under, line = k + 0.5. NaN when unavailable. */
  static double rate(double line, double over, double under) {
    if (!(over > 1) || !(under > 1) || !halfLine(line)) return Double.NaN;
    double target = pUnder(over, under);
    if (!(target > 0 && target < 1)) return Double.NaN;
    int k = (int) Math.floor(line);
    double lo = 0, hi = 10;
    int guard = 0;
    while (cdf(k, hi) > target && guard++ < 40) hi *= 2;
    for (int i = 0; i < 200 && hi - lo > 1e-10; i++) {
      double mid = (lo + hi) / 2;
      if (cdf(k, mid) > target) lo = mid; else hi = mid;
    }
    return (lo + hi) / 2;
  }

  static boolean halfLine(double line) { return Math.abs(line - Math.floor(line) - 0.5) < 1e-9; }

  /** P(Xh - Xa > L) for independent Poisson counts. */
  static double pMarginGreater(double lh, double la, double L) {
    int hmax = (int) (lh + 12 * Math.sqrt(lh + 1) + 30), amax = (int) (la + 12 * Math.sqrt(la + 1) + 30);
    double[] ph = new double[hmax + 2];
    for (int i = 0; i <= hmax; i++) ph[i] = Math.exp(lnPmf(i, lh));
    double[] sf = new double[hmax + 3];                     // sf[i] = P(Xh >= i)
    for (int i = hmax + 1; i >= 0; i--) sf[i] = sf[i + 1] + (i <= hmax ? ph[i] : 0);
    double p = 0;
    for (int a = 0; a <= amax; a++) {
      double pa = Math.exp(lnPmf(a, la));
      int need = (int) Math.floor(L + a) + 1;               // Xh > L + a
      if (need < 0) need = 0;
      p += pa * (need > hmax + 1 ? 0 : sf[need]);
    }
    return p;
  }

  // ------------------------------------------------------------------ JSON helpers

  static double num(JSONObject o, String k) {
    if (o == null || o.isNull(k)) return Double.NaN;
    Object v = o.opt(k);
    if (v instanceof Number) return ((Number) v).doubleValue();
    if (v instanceof String) {
      try { return Double.parseDouble(((String) v).trim()); } catch (NumberFormatException e) { return Double.NaN; }
    }
    return Double.NaN;
  }

  private static String str(JSONObject o, String k) {
    if (o == null || o.isNull(k)) return "";
    return String.valueOf(o.opt(k));
  }

  private static JSONObject obj(JSONObject o, String k) { return o == null ? null : o.optJSONObject(k); }

  /** First stats feed whose key starts with the prefix: its [0].data object. */
  private static JSONObject feed(JSONObject S, String prefix) {
    if (S == null) return null;
    Iterator<String> it = S.keys();
    while (it.hasNext()) {
      String k = it.next();
      if (!k.startsWith(prefix)) continue;
      JSONArray a = S.optJSONArray(k);
      JSONObject first = a == null ? null : a.optJSONObject(0);
      JSONObject d = first == null ? null : first.optJSONObject("data");
      if (d != null) return d;
    }
    return null;
  }

  // ------------------------------------------------------------------ markets

  private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.US); }

  /** Complete market with this name (case-insensitive) holding the most usable lines. */
  private static JSONObject bestMarket(JSONArray markets, String... names) {
    JSONObject best = null;
    int bestLines = -1;
    if (markets == null) return null;
    for (int i = 0; i < markets.length(); i++) {
      JSONObject m = markets.optJSONObject(i);
      if (m == null || !"complete".equals(m.optString("status"))) continue;
      String n = norm(m.optString("marketName"));
      boolean hit = false;
      for (String w : names) if (n.equals(w)) hit = true;
      if (!hit) continue;
      JSONObject v = m.optJSONObject("values");
      if (v == null) continue;
      int c = lines(v).size();
      if (c > bestLines) { bestLines = c; best = m; }
    }
    return best;
  }

  /** {line, over, under} for each half-point line with both prices above 1, lowest line first. */
  static List<double[]> lines(JSONObject values) {
    List<double[]> out = new ArrayList<>();
    if (values == null) return out;
    Iterator<String> it = values.keys();
    while (it.hasNext()) {
      String key = it.next();
      JSONObject p = values.optJSONObject(key);
      if (p == null) continue;
      double o = num(p, "Over"), u = num(p, "Under");
      double line;
      try { line = Double.parseDouble(key.trim()); } catch (NumberFormatException e) { continue; }
      if (!(o > 1) || !(u > 1) || !halfLine(line)) continue;
      out.add(new double[] {line, o, u});
    }
    out.sort((a, b) -> Double.compare(a[0], b[0]));
    return out;
  }

  /** The line with the Over probability closest to 50%: {line, over, under}. */
  private static double[] nearestHalf(List<double[]> ls) {
    double[] best = null;
    double gap = 1e9;
    for (double[] l : ls) {
      double g = Math.abs(pUnder(l[1], l[2]) - 0.5);
      if (g < gap) { gap = g; best = l; }
    }
    return best;
  }

  private static double marketRate(JSONArray markets, String... names) {
    JSONObject m = bestMarket(markets, names);
    if (m == null) return Double.NaN;
    double[] l = nearestHalf(lines(m.optJSONObject("values")));
    return l == null ? Double.NaN : rate(l[0], l[1], l[2]);
  }

  // ------------------------------------------------------------------ last five

  static final class Game { double pf = Double.NaN, pa = Double.NaN, pf1 = Double.NaN, pa1 = Double.NaN, pf2 = Double.NaN, pa2 = Double.NaN; }

  /** The team's last five completed games (newest first): null when it has fewer than five. */
  static List<Game> lastFive(JSONObject S, String uid) {
    if (uid.length() == 0) return null;
    JSONObject d = feed(S, "stats_team_seasonmatches/" + uid + "/");
    if (d == null && S != null && S.optJSONArray("stats_team_seasonmatches/" + uid) != null) {
      JSONObject first = S.optJSONArray("stats_team_seasonmatches/" + uid).optJSONObject(0);
      d = first == null ? null : first.optJSONObject("data");
    }
    JSONObject ms = obj(d, "matches");
    if (ms == null) return null;
    List<JSONObject> done = new ArrayList<>();
    Iterator<String> it = ms.keys();
    while (it.hasNext()) {
      JSONObject m = ms.optJSONObject(it.next());
      if (m == null) continue;
      JSONObject r = obj(m, "result");
      if (r == null || Double.isNaN(num(r, "home")) || Double.isNaN(num(r, "away"))) continue;
      done.add(m);
    }
    done.sort((x, y) -> Double.compare(num(obj(y, "time"), "uts"), num(obj(x, "time"), "uts")));
    if (done.size() < 5) return null;
    List<Game> out = new ArrayList<>();
    for (int i = 0; i < 5; i++) {
      JSONObject m = done.get(i);
      JSONObject teams = obj(m, "teams");
      boolean home = uid.equals(str(obj(teams, "home"), "uid"));
      boolean away = uid.equals(str(obj(teams, "away"), "uid"));
      Game g = new Game();
      if (home == away) { out.add(g); continue; }      // cannot tell which side the team was on
      JSONObject per = obj(m, "periods");
      String me = home ? "home" : "away", op = home ? "away" : "home";
      g.pf = num(obj(per, "ft"), me); g.pa = num(obj(per, "ft"), op);
      g.pf1 = num(obj(per, "p1"), me); g.pa1 = num(obj(per, "p1"), op);
      g.pf2 = num(obj(per, "p2"), me); g.pa2 = num(obj(per, "p2"), op);
      out.add(g);
    }
    return out;
  }

  private interface Get { double of(Game g); }

  private static double avg(List<Game> gs, Get f) {
    double s = 0;
    for (Game g : gs) { double v = f.of(g); if (Double.isNaN(v)) return Double.NaN; s += v; }
    return s / gs.size();
  }

  /** {homeRate, awayRate} from one set of averages, or null. */
  private static double[] statRates(double pfH, double paH, double pfA, double paA) {
    if (Double.isNaN(pfH) || Double.isNaN(paH) || Double.isNaN(pfA) || Double.isNaN(paA)) return null;
    double base = (pfH + paH + pfA + paA) / 4;
    if (!(base > 0) || !(paH > 0) || !(paA > 0)) return null;
    return new double[] {pfH * paA / base, pfA * paH / base};
  }

  // ------------------------------------------------------------------ run

  /** Everything the simulation needs, decided from the match data. */
  static final class Plan {
    double rateH, rateA;          // full-game expected points
    double share1H, share1A;      // first-half share (NaN = flat split)
    String source;                // STAT or ODDS
    String split;                 // how the halves were split
    final List<String> flags = new ArrayList<>();
    String missing;               // non-null: no complete prediction
    int periods, plen;
    JSONArray markets;
  }

  static Plan plan(JSONObject m) {
    Plan p = new Plan();
    JSONObject st = obj(m, "stats");
    JSONObject S = obj(st, "stats") != null ? obj(st, "stats") : st;
    p.markets = m.optJSONArray("markets");
    JSONObject info = feed(S, "match_info/");
    JSONObject mi = obj(info, "match");
    double np = num(mi, "numberofperiods"), pl = num(mi, "periodlength");
    if (Double.isNaN(np) || Double.isNaN(pl) || np < 1 || pl < 1) { p.missing = "clock unavailable (periods / minutes per period not in the export)"; return p; }
    p.periods = (int) np; p.plen = (int) pl;
    JSONObject teams = obj(mi, "teams");
    String hid = str(obj(teams, "home"), "uid"), aid = str(obj(teams, "away"), "uid");

    // ---- stat rate (primary) ----
    List<Game> gh = lastFive(S, hid), ga = lastFive(S, aid);
    double[] stat = null, stat1 = null, stat2 = null;
    if (gh != null && ga != null) {
      stat = statRates(avg(gh, g -> g.pf), avg(gh, g -> g.pa), avg(ga, g -> g.pf), avg(ga, g -> g.pa));
      stat1 = statRates(avg(gh, g -> g.pf1), avg(gh, g -> g.pa1), avg(ga, g -> g.pf1), avg(ga, g -> g.pa1));
      stat2 = statRates(avg(gh, g -> g.pf2), avg(gh, g -> g.pa2), avg(ga, g -> g.pf2), avg(ga, g -> g.pa2));
    }

    // ---- odds rate (fallback) ----
    final String[] HT = {"home team over/under (incl. overtime)", "home team over/under"};
    final String[] AT = {"away team over/under (incl. overtime)", "away team over/under"};
    double oddsH = marketRate(p.markets, HT), oddsA = marketRate(p.markets, AT);

    if (stat != null) {
      p.rateH = stat[0]; p.rateA = stat[1]; p.source = "STAT";
      p.flags.add("SCOPE_REGULATION");
    } else if (!Double.isNaN(oddsH) && !Double.isNaN(oddsA)) {
      p.rateH = oddsH; p.rateA = oddsA; p.source = "ODDS";
      p.flags.add("RATES_FROM_ODDS");
      p.flags.add("SCOPE_INCLUDES_OT_MARKETS_NO_OT_SIMULATED");
    } else {
      p.missing = "no complete prediction: fewer than five finished games for a team and no home/away team points lines";
      return p;
    }

    // ---- half split ----
    if (p.periods != 2) {
      p.share1H = p.share1A = Double.NaN;
      p.split = "FLAT";
      p.flags.add("PERIOD_SPLIT_NOT_FROM_ODDS");
      return p;
    }
    if (stat != null && stat1 != null && stat2 != null) {
      p.share1H = stat1[0] / (stat1[0] + stat2[0]);
      p.share1A = stat1[1] / (stat1[1] + stat2[1]);
      p.split = "STAT";
      return p;
    }
    if (stat != null) p.flags.add("FULL_GAME_STAT__HALF_SHARE_ODDS");
    // Source 1: direct team half markets
    double h1 = marketRate(p.markets, "1st half - home team over/under"), h2 = marketRate(p.markets, "2nd half - home team over/under");
    double a1 = marketRate(p.markets, "1st half - away team over/under"), a2 = marketRate(p.markets, "2nd half - away team over/under");
    if (Double.isNaN(h2) && !Double.isNaN(h1) && !Double.isNaN(oddsH)) { double v = oddsH - h1; if (v > 0) h2 = v; }
    if (Double.isNaN(a2) && !Double.isNaN(a1) && !Double.isNaN(oddsA)) { double v = oddsA - a1; if (v > 0) a2 = v; }
    if (!Double.isNaN(h1) && !Double.isNaN(h2) && !Double.isNaN(a1) && !Double.isNaN(a2)) {
      p.share1H = h1 / (h1 + h2); p.share1A = a1 / (a1 + a2); p.split = "ODDS_TEAM_HALVES";
      return p;
    }
    // Source 2: half totals plus half handicaps
    double s1 = marketRate(p.markets, "1st half - over/under"), s2 = marketRate(p.markets, "2nd half - over/under");
    if (!Double.isNaN(s1) && !Double.isNaN(s2)) {
      double d1 = halfMargin(p.markets, "1st half - asian handicap", s1), d2 = halfMargin(p.markets, "2nd half - asian handicap", s2);
      if (!Double.isNaN(d1) && !Double.isNaN(d2)) {
        double hh1 = (s1 + d1) / 2, ha1 = (s1 - d1) / 2, hh2 = (s2 + d2) / 2, ha2 = (s2 - d2) / 2;
        p.share1H = hh1 / (hh1 + hh2); p.share1A = ha1 / (ha1 + ha2); p.split = "ODDS_HALF_TOTALS_HANDICAPS";
        return p;
      }
      // Source 3: match-level share, same for both teams
      p.share1H = p.share1A = s1 / (s1 + s2); p.split = "ODDS_MATCH_SHARE";
      p.flags.add("PERIOD_SPLIT_FROM_MATCH_TOTALS");
      return p;
    }
    p.missing = "no half split (no last-five half scores and no half markets in the export)";
    return p;
  }

  /** Expected margin d (home minus away) of one half, from the half handicap line nearest 50%. NaN when unavailable. */
  static double halfMargin(JSONArray markets, String name, double S) {
    JSONObject m = bestHandicap(markets, name);
    if (m == null) return Double.NaN;
    JSONObject v = m.optJSONObject("values");
    double bestGap = 1e9, L = Double.NaN, ph = Double.NaN;
    Iterator<String> it = v.keys();
    while (it.hasNext()) {
      String key = it.next().trim();
      if (!key.startsWith("-")) continue;                  // "-L" is the home side, "+L" the away side
      double line;
      try { line = Double.parseDouble(key.substring(1)); } catch (NumberFormatException e) { continue; }
      if (!halfLine(line)) continue;
      double oh = num(v, key), oa = num(v, "+" + key.substring(1));
      if (!(oh > 1) || !(oa > 1)) continue;
      double pHome = pUnder(oa, oh);                        // margin-free chance of the home side
      double gap = Math.abs(pHome - 0.5);
      if (gap < bestGap) { bestGap = gap; L = line; ph = pHome; }
    }
    if (Double.isNaN(L)) return Double.NaN;
    final double fL = L, fP = ph;
    double lo = -S + 1e-9, hi = S - 1e-9;
    if (pMarginGreater((S + lo) / 2, (S - lo) / 2, fL) > fP || pMarginGreater((S + hi) / 2, (S - hi) / 2, fL) < fP) return Double.NaN;
    for (int i = 0; i < 60; i++) {
      double mid = (lo + hi) / 2;
      if (pMarginGreater((S + mid) / 2, (S - mid) / 2, fL) < fP) lo = mid; else hi = mid;
    }
    return (lo + hi) / 2;
  }

  private static JSONObject bestHandicap(JSONArray markets, String name) {
    if (markets == null) return null;
    for (int i = 0; i < markets.length(); i++) {
      JSONObject m = markets.optJSONObject(i);
      if (m != null && "complete".equals(m.optString("status")) && name.equals(norm(m.optString("marketName"))) && m.optJSONObject("values") != null) return m;
    }
    return null;
  }

  // ------------------------------------------------------------------ simulation

  static final class Sim { int[] home = new int[N], away = new int[N], total = new int[N]; double avgH, avgA; }

  static Sim simulate(Plan p, long seed) {
    int P = p.periods, plen = p.plen;
    double[][] fill = new double[2][P];
    for (int t = 0; t < 2; t++) {
      double lam = t == 0 ? p.rateH : p.rateA;
      for (int q = 0; q < P; q++) {
        double share;
        if (P == 2 && !Double.isNaN(p.share1H)) {
          double s1 = t == 0 ? p.share1H : p.share1A;
          share = q == 0 ? s1 : 1 - s1;
        } else share = 1.0 / P;
        fill[t][q] = lam * share / plen;
      }
    }
    Rng r = new Rng(seed);
    Sim sim = new Sim();
    double sumH = 0, sumA = 0;
    int minutes = P * plen;
    for (int i = 0; i < N; i++) {
      double lh = 0, la = 0;
      double th = -Math.log(r.u()), ta = -Math.log(r.u());
      int h = 0, a = 0;
      for (int m = 0; m < minutes; m++) {
        int q = m / plen;
        lh += fill[0][q];
        while (lh >= th) { h++; lh -= th; th = -Math.log(r.u()); }
        la += fill[1][q];
        while (la >= ta) { a++; la -= ta; ta = -Math.log(r.u()); }
      }
      sim.home[i] = h; sim.away[i] = a; sim.total[i] = h + a;
      sumH += h; sumA += a;
    }
    sim.avgH = sumH / N; sim.avgA = sumA / N;
    return sim;
  }

  // ------------------------------------------------------------------ selection

  private static boolean inRanges(double odds, double[] ranges) {
    if (ranges == null) return odds >= MIN_ODDS && odds <= MAX_ODDS;
    for (int i = 0; i + 1 < ranges.length; i += 2) if (odds >= ranges[i] && odds <= ranges[i + 1]) return true;
    return false;
  }

  /**
   * The three markets the app plays, full game incl. overtime: total points, home team points, away team points.
   * Every Over / Under row of them with odds in the range -> the row with the highest simulator %.
   */
  static Pick select(Plan p, Sim sim, double[] ranges) {
    Pick k = new Pick();
    k.rateSource = p.source;
    k.expHome = sim.avgH; k.expAway = sim.avgA;
    k.flags.addAll(p.flags);
    final String[][] names = {
      {"over/under (incl. overtime)", "over/under"},
      {"home team over/under (incl. overtime)", "home team over/under"},
      {"away team over/under (incl. overtime)", "away team over/under"}};
    final String[] kinds = {"Total points", "Home team points", "Away team points"};
    final int[][] points = {sim.total, sim.home, sim.away};
    int found = 0;
    double bestPct = -1;
    for (int m = 0; m < 3; m++) {
      JSONObject tm = bestMarket(p.markets, names[m]);
      if (tm == null) continue;
      List<double[]> ls = lines(tm.optJSONObject("values"));
      if (ls.isEmpty()) continue;
      found++;
      int max = 0;
      for (int t : points[m]) if (t > max) max = t;
      int[] hist = new int[max + 2];
      for (int t : points[m]) hist[t]++;
      for (double[] l : ls) {
        int over = 0;
        int from = (int) Math.floor(l[0]) + 1;                 // points > line
        for (int v = Math.max(from, 0); v < hist.length; v++) over += hist[v];
        double overPct = over * 100.0 / N, underPct = 100 - overPct;
        if (inRanges(l[1], ranges) && overPct > bestPct) { bestPct = overPct; fillPick(k, tm, kinds[m], "Over", l[0], l[1], overPct); }
        if (inRanges(l[2], ranges) && underPct > bestPct) { bestPct = underPct; fillPick(k, tm, kinds[m], "Under", l[0], l[2], underPct); }
      }
    }
    if (found == 0) {
      k.reason = "Dropped: no complete total points, home team points or away team points market in the match data.";
    } else if (!k.ok) {
      k.reason = ranges == null ? "Dropped: no row of total / home team / away team points has odds of 1.39 to 1.47."
                                : "Dropped: no row of total / home team / away team points has odds inside the chosen ranges.";
    }
    return k;
  }

  private static void fillPick(Pick k, JSONObject tm, String kind, String side, double line, double odds, double pct) {
    k.ok = true;
    k.market = tm.optString("marketName");
    k.side = side;
    k.line = String.format(Locale.US, "%.1f", line);
    k.odds = odds;
    k.pct = pct;
    k.reason = String.format(Locale.US, "%s %s %s @%s, simulator %.1f%% (%s rates, expected %.1f + %.1f)",
        kind, side, k.line, odds, pct, k.rateSource, k.expHome, k.expAway);
  }

  // ------------------------------------------------------------------ entry point

  /** ranges == null: default odds 1.39 to 1.47. Otherwise flat pairs {lo, hi, lo, hi, ...}. */
  public static Pick run(JSONObject match, double[] ranges, long seed) {
    Pick k = new Pick();
    try {
      JSONObject mt = obj(match, "match");
      k.home = str(mt, "homeTeam"); k.away = str(mt, "awayTeam");
      Plan p = plan(match);
      if (p.missing != null) { k.reason = "No simulation. " + p.missing; return k; }
      Sim sim = simulate(p, seed);
      Pick q = select(p, sim, ranges);
      q.home = k.home; q.away = k.away;
      return q;
    } catch (Throwable e) {
      k.reason = "Error: " + e;
      return k;
    }
  }
}
