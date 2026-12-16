package com.babayaga.scrapetest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The markets the football simulator rates and the app plays: Over/Under of the total goals, of the home team goals and of
 * the away team goals, full game, normal lines. All other markets are dropped.
 *
 * The simulator gives the goals of every simulated match as a score (home, away) for full time, the first half and
 * the second half. A market is rated by counting the simulated matches it wins. A whole-number line (Over 2,
 * Asian Handicap +1.0, Draw No Bet) can be a push: the stake comes back, those matches do not count
 * either way, and the percentage is wins / (matches - pushes).
 *
 * Rated: 1X2, Double Chance, Draw No Bet, GG/NG (both teams to score: Yes and No), Over/Under (and O/U),
 * Home Team and Away Team Over/Under, Handicap (3-way, line like 1:0), Asian Handicap, Asian Over/Under, Odd/Even,
 * Home Team and Away Team Odd/Even, Home Team and Away Team Clean Sheet. Each one for full time and with the
 * "1st Half - " and "2nd Half - " prefixes. Anything else (combos with "&", 1UP/2UP, Exact Goals, Correct Score,
 * Goal Bounds and so on) is ignored. Quarter lines (.25 / .75) are ignored.
 */
final class Markets {

  /** Goals above this count as this many (the tables stay small). */
  static final int CAP = 15;

  /** How many simulated matches ended with each score. */
  static final class Hist {
    final long[][] c = new long[CAP + 1][CAP + 1];
    void add(int h, int a) { c[Math.max(0, Math.min(h, CAP))][Math.max(0, Math.min(a, CAP))]++; }
  }

  /** One thing the bookmaker offers, with its simulated result. */
  static final class Cand {
    String market = "";       // market name as in the match data
    String label = "";        // selection label as in the match data (Over, Home, Home or Draw, Yes ...)
    String line = "";         // line as in the match data ("2.5", "1:0", "+0.5"), "" when the market has none
    double odds;
    long wins, voids;
  }

  /** 1 = win, 0 = lose, -1 = push (stake back) for a score. */
  private interface Rule { int res(int h, int a); }

  private static final int WIN = 1, LOSE = 0, PUSH = -1;

  /** The only markets the app plays: Over/Under of the total goals, of the home team and of the away team (no Asian lines). */
  private static final java.util.Set<String> LOCKED = new java.util.HashSet<>(java.util.Arrays.asList(
      "over/under", "o/u", "home team over/under", "away team over/under"));

  /** All rateable candidates of a match. needComplete: real football exports carry a status; vFootball does not. */
  static List<Cand> candidates(JSONArray markets, Hist ft, Hist h1, Hist h2) {
    List<Cand> out = new ArrayList<>();
    if (markets == null) return out;
    for (int i = 0; i < markets.length(); i++) {
      JSONObject m = markets.optJSONObject(i);
      if (m == null) continue;
      String status = m.optString("status", "");
      if (status.length() > 0 && !status.equals("null") && !status.equals("complete")) continue;
      String name = m.optString("marketName", "").trim();
      if (name.length() == 0) continue;
      String lower = name.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
      int period = 0;
      String base = lower;
      if (lower.startsWith("1st half - ")) { period = 1; base = lower.substring(11); }
      else if (lower.startsWith("2nd half - ")) { period = 2; base = lower.substring(11); }
      if (period != 0 || !LOCKED.contains(base)) continue;      // locked: total goals, home team goals, away team goals, full game
      Hist hist = period == 0 ? ft : period == 1 ? h1 : h2;
      JSONArray sels = m.optJSONArray("selections");
      if (sels == null) continue;
      for (int j = 0; j < sels.length(); j++) {
        JSONObject s = sels.optJSONObject(j);
        if (s == null) continue;
        if (s.optBoolean("unresolved", false) || s.optBoolean("locked", false)) continue;
        if (s.isNull("odds")) continue;
        double odds = s.optDouble("odds", Double.NaN);
        if (!(odds > 1.0)) continue;
        if (s.isNull("label")) continue;
        String label = s.optString("label", "").trim();
        String line = s.isNull("line") ? "" : s.optString("line", "").trim();
        Rule r = rule(base, label, line);
        if (r == null) continue;
        Cand c = new Cand();
        c.market = name;
        c.label = label;
        c.line = line;
        c.odds = odds;
        for (int h = 0; h <= CAP; h++) {
          for (int a = 0; a <= CAP; a++) {
            long n = hist.c[h][a];
            if (n == 0) continue;
            int v = r.res(h, a);
            if (v == WIN) c.wins += n;
            else if (v == PUSH) c.voids += n;
          }
        }
        out.add(c);
      }
    }
    return out;
  }

  // ------------------------------------------------------------------ the rules

  private static boolean lineOk(double x) {
    double f = Math.abs(x - Math.floor(x));
    return f < 1e-9 || Math.abs(f - 0.5) < 1e-9;
  }

  private static Double num(String s) {
    try {
      double d = Double.parseDouble(s.trim().replace("+", ""));
      return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
    } catch (Exception e) {
      return null;
    }
  }

  /** Total, over a line (whole line: equal = push). */
  private static Rule totalOver(final boolean over, final double line, final int which) {
    return (h, a) -> {
      int g = which == 0 ? h + a : which == 1 ? h : a;
      if (g == line) return PUSH;
      return (over ? g > line : g < line) ? WIN : LOSE;
    };
  }

  private static Rule rule(String base, String label, String line) {
    String l = label.toLowerCase(Locale.ROOT);
    switch (base) {
      case "1x2": {
        if (l.equals("home")) return (h, a) -> h > a ? WIN : LOSE;
        if (l.equals("draw")) return (h, a) -> h == a ? WIN : LOSE;
        if (l.equals("away")) return (h, a) -> a > h ? WIN : LOSE;
        return null;
      }
      case "double chance": {
        if (l.equals("home or draw")) return (h, a) -> h >= a ? WIN : LOSE;
        if (l.equals("home or away")) return (h, a) -> h != a ? WIN : LOSE;
        if (l.equals("draw or away")) return (h, a) -> a >= h ? WIN : LOSE;
        return null;
      }
      case "draw no bet": {
        if (l.equals("home")) return (h, a) -> h == a ? PUSH : (h > a ? WIN : LOSE);
        if (l.equals("away")) return (h, a) -> h == a ? PUSH : (a > h ? WIN : LOSE);
        return null;
      }
      case "gg/ng": {
        if (l.equals("yes")) return (h, a) -> h >= 1 && a >= 1 ? WIN : LOSE;
        if (l.equals("no")) return (h, a) -> h >= 1 && a >= 1 ? LOSE : WIN;
        return null;
      }
      case "over/under":
      case "o/u":
      case "asian over/under":
      case "home team over/under":
      case "away team over/under": {
        int which = base.startsWith("home team") ? 1 : base.startsWith("away team") ? 2 : 0;
        Double x = num(line);
        if (x == null || !lineOk(x)) return null;
        if (l.equals("over")) return totalOver(true, x, which);
        if (l.equals("under")) return totalOver(false, x, which);
        return null;
      }
      case "handicap": {
        int c = line.indexOf(':');
        if (c <= 0) return null;
        final int x, y;
        try {
          x = Integer.parseInt(line.substring(0, c).trim());
          y = Integer.parseInt(line.substring(c + 1).trim());
        } catch (Exception e) {
          return null;
        }
        if (l.equals("home")) return (h, a) -> h + x > a + y ? WIN : LOSE;
        if (l.equals("draw")) return (h, a) -> h + x == a + y ? WIN : LOSE;
        if (l.equals("away")) return (h, a) -> h + x < a + y ? WIN : LOSE;
        return null;
      }
      case "asian handicap": {
        final Double x = num(line);
        if (x == null || !lineOk(x)) return null;
        if (l.equals("home")) return (h, a) -> {
          double d = h + x - a;
          return d == 0 ? PUSH : d > 0 ? WIN : LOSE;
        };
        if (l.equals("away")) return (h, a) -> {
          double d = a + x - h;
          return d == 0 ? PUSH : d > 0 ? WIN : LOSE;
        };
        return null;
      }
      case "odd/even":
      case "home team odd/even":
      case "away team odd/even": {
        final int which = base.startsWith("home team") ? 1 : base.startsWith("away team") ? 2 : 0;
        if (l.equals("odd")) return (h, a) -> ((which == 0 ? h + a : which == 1 ? h : a) % 2 == 1) ? WIN : LOSE;
        if (l.equals("even")) return (h, a) -> ((which == 0 ? h + a : which == 1 ? h : a) % 2 == 0) ? WIN : LOSE;
        return null;
      }
      case "home team clean sheet": {            // the home team concedes nothing: the away team does not score
        if (l.equals("yes")) return (h, a) -> a == 0 ? WIN : LOSE;
        if (l.equals("no")) return (h, a) -> a == 0 ? LOSE : WIN;
        return null;
      }
      case "away team clean sheet": {
        if (l.equals("yes")) return (h, a) -> h == 0 ? WIN : LOSE;
        if (l.equals("no")) return (h, a) -> h == 0 ? LOSE : WIN;
        return null;
      }
      default:
        return null;
    }
  }
}
