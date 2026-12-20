package com.babayaga.scrapetest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The number arrangements and the random removal.
 *
 * Positions are slip positions, 1 = first match added. An arrangement has a pool (matches needed)
 * and a list of bets; each bet keeps some of the pool's positions and removes the rest.
 *
 *   9/21/21    keep 9 of 21, 21 bets   (scraper table)
 *   7/21/21    keep 7 of 21, 21 bets   (the user's table of 14 numbers REMOVED per bet; the other 7 are kept)
 *   custom     any of the 21 bets of 9/21/21 or 7/21/21 that the user ticks (Plan.subset)
 *
 * The other arrangements (7/32/64, 8/40/180, 9/49/112 and the basketball 14/49/147) are no longer offered; the user
 * will send the next ones as defaults. Their tables are in the repository history.
 */
public final class Arrangements {

  // ---- tables (groups separated by ';', numbers by ' ') ------------------------------------

  private static final String T21 =
      "3 4 5 8 10 13 15 18 21;5 6 7 9 12 14 17 19 20;1 2 5 10 13 14 15 18 19;1 3 6 8 11 13 15 16 21;1 4 7 8"
    + " 10 12 17 18 21;2 3 7 9 11 14 16 19 20;2 4 6 9 11 12 16 17 20;1 3 4 5 8 13 15 18 21;2 3 7 10 12 14 1"
    + "7 19 20;3 4 6 9 13 14 15 18 19;1 5 6 10 11 13 15 16 21;2 4 5 6 8 12 17 18 21;1 2 7 9 11 14 16 19 20;"
    + "7 8 9 10 11 12 16 17 20;3 4 5 8 10 15 16 19 20;5 6 7 9 11 13 14 18 21;1 2 5 10 11 13 15 19 20;1 3 6 "
    + "8 12 16 17 19 20;1 4 7 8 10 14 15 16 21;2 3 7 9 11 12 13 17 18;2 4 6 9 12 14 17 18 21";

  /** 7/21/21: for each of the 21 bets, the 14 positions that are REMOVED (the other 7 of the 21 are kept). */
  private static final String R7 =
      "4 5 6 7 10 12 13 14 15 16 17 18 20 21;5 6 7 10 11 13 14 15 16 17 18 19 20 21;5 6 7 8 10 11 12 13 15 16 17 19 20 21;5 6 7 8 9 10 11 12 16 17 18 19 20 21;1 5 6 7 8 9 10 11 12 15 18 19 20 21;1 2 5 7 8 9 10 11 12 15 17 18 19 20;1 2 3 6 7 8 9 11 12 15 17 18 19 20;"
    + "1 2 3 4 6 8 9 10 12 15 17 18 19 20;1 2 3 4 6 9 10 11 12 14 15 17 18 19;1 2 3 4 6 8 10 11 12 13 14 15 17 18;2 3 4 6 8 9 10 11 13 14 15 16 17 18;1 3 4 6 8 9 10 11 13 14 15 16 17 21;1 2 4 5 6 8 9 10 11 13 14 16 17 21;1 2 3 5 6 7 8 9 10 11 13 14 16 21;"
    + "1 2 3 4 5 7 8 9 10 11 13 16 20 21;1 2 3 4 5 7 8 9 11 14 16 19 20 21;1 2 3 4 5 7 8 9 12 13 14 19 20 21;1 2 3 4 5 7 9 12 13 14 16 18 19 20;1 2 3 4 7 12 13 14 15 16 18 19 20 21;2 3 4 5 12 13 14 15 16 17 18 19 20 21;3 4 5 6 7 12 13 14 15 16 17 18 19 21";

  public static final class Plan {
    public final String code;       // button text: keep/pool/bets
    public final int pool, keep, bets;
    private final int[][] groups;   // bets x keep, positions 1..pool, ascending
    Plan(String code, int pool, int keep, int[][] groups) {
      this.code = code; this.pool = pool; this.keep = keep; this.groups = groups; this.bets = groups.length;
    }
    /** Positions (1..pool) this bet keeps. */
    public int[] keepOf(int bet) { return groups[bet]; }
    /** Positions (1..pool) this bet removes. */
    public int[] removeOf(int bet) {
      boolean[] k = new boolean[pool + 1];
      for (int p : groups[bet]) k[p] = true;
      int[] out = new int[pool - keep];
      int j = 0;
      for (int p = 1; p <= pool; p++) if (!k[p]) out[j++] = p;
      return out;
    }
  }

  private static int[][] parse(String s) {
    String[] rows = s.split(";");
    int[][] out = new int[rows.length][];
    for (int i = 0; i < rows.length; i++) {
      String[] t = rows[i].trim().split(" ");
      out[i] = new int[t.length];
      for (int j = 0; j < t.length; j++) out[i][j] = Integer.parseInt(t[j]);
    }
    return out;
  }

  /** 9/21/21 keeps the table as it is; 7/21/21 keeps what the table does not remove. */
  private static int[][] keepFromRemoved(String removed) {
    int[][] rem = parse(removed);
    int[][] out = new int[rem.length][];
    for (int i = 0; i < rem.length; i++) {
      boolean[] gone = new boolean[22];
      for (int p : rem[i]) gone[p] = true;
      int[] keep = new int[21 - rem[i].length];
      int j = 0;
      for (int p = 1; p <= 21; p++) if (!gone[p]) keep[j++] = p;
      out[i] = keep;
    }
    return out;
  }

  /** The arrangements offered as buttons. */
  public static final Plan[] ALL = {
    new Plan("9/21/21", 21, 9, parse(T21)),
    new Plan("7/21/21", 21, 7, keepFromRemoved(R7))
  };

  /** A plan made of only some of the bets of {@code base} (0-based bet numbers, in the order given, no repeats). */
  public static Plan subset(Plan base, int[] bets, String code) {
    int[][] g = new int[bets.length][];
    for (int i = 0; i < bets.length; i++) g[i] = base.keepOf(bets[i]);
    return new Plan(code, base.pool, base.keep, g);
  }

  /** The slip totals at which the walk stops by itself: the pool of every arrangement offered. */
  public static int[] totals() {
    java.util.TreeSet<Integer> s = new java.util.TreeSet<>();
    for (Plan p : ALL) s.add(p.pool);
    int[] out = new int[s.size()];
    int i = 0;
    for (int v : s) out[i++] = v;
    return out;
  }

  /** Smallest pool: fewer matches than this and everything is dropped. */
  public static final int SMALLEST = 21;

  // ------------------------------------------------------------------ random removal

  /** Same as the other overload, with every match in one group. */
  public static List<int[]> versions(double[] odds, int target, int n, long seed) {
    return versions(odds, null, target, n, seed);
  }

  /**
   * N different versions of the arrangement total. Each version keeps {@code target} of the {@code odds.length}
   * matches (positions 1-based, ascending) and is found by its own simulated annealing run that prefers to drop
   * the higher-odds matches while still moving about at random. No two versions are the same.
   *
   * {@code group[i]} is the odds range match i came from (any number; the same number = the same range).
   * The removals are spread over the ranges: when the number of removals is at least the number of ranges present,
   * EVERY range loses at least one match; when there are fewer removals than ranges, no range loses two.
   * Returns fewer than n versions only when fewer distinct versions exist.
   */
  public static List<int[]> versions(double[] odds, int[] group, int target, int n, long seed) {
    int m = odds.length;
    List<int[]> out = new ArrayList<>();
    if (target > m || target < 1) return out;
    if (m == target) { int[] all = new int[m]; for (int i = 0; i < m; i++) all[i] = i + 1; out.add(all); return out; }
    int[] g = new int[m];                              // 0..G-1
    int groups = 0;
    {
      java.util.Map<Integer, Integer> ids = new java.util.HashMap<>();
      for (int i = 0; i < m; i++) {
        int raw = group == null || i >= group.length ? 0 : group[i];
        Integer id = ids.get(raw);
        if (id == null) { id = ids.size(); ids.put(raw, id); }
        g[i] = id;
      }
      groups = ids.size();
    }
    long possible = combinations(m, target, n);
    int want = (int) Math.min(n, possible);
    Random rnd = new Random(seed);
    double mean = 0;
    for (double o : odds) mean += o;
    mean /= m;
    double var = 0;
    for (double o : odds) var += (o - mean) * (o - mean);
    double sigma = Math.max(0.02, Math.sqrt(var / m));
    Set<String> seen = new HashSet<>();
    int attempts = 0;
    final int limit = 60 * want + 500;                 // the ranges can make fewer distinct versions possible
    while (out.size() < want && attempts < limit) {
      boolean[] keep = anneal(odds, g, groups, target, sigma, rnd, attempts < 40 * want);
      attempts++;
      int[] k = positions(keep);
      if (seen.add(java.util.Arrays.toString(k))) out.add(k);
    }
    return out;
  }

  /** True when the removals are spread as asked: every range at least once, or (fewer removals than ranges) none twice. */
  static boolean spread(boolean[] keep, int[] g, int groups) {
    int[] c = new int[groups];
    int removed = 0;
    for (int i = 0; i < keep.length; i++) if (!keep[i]) { c[g[i]]++; removed++; }
    for (int x : c) {
      if (removed >= groups ? x < 1 : x > 1) return false;
    }
    return true;
  }

  /** A random removal that follows the spread rule (best effort when a range is too small to give what it must). */
  private static boolean[] spreadKeep(int[] g, int groups, int target, Random rnd) {
    int m = g.length, removals = m - target;
    boolean[] keep = new boolean[m];
    java.util.Arrays.fill(keep, true);
    List<List<Integer>> members = new ArrayList<>();
    for (int k = 0; k < groups; k++) members.add(new ArrayList<>());
    for (int i = 0; i < m; i++) members.get(g[i]).add(i);
    List<Integer> order = new ArrayList<>();
    for (int k = 0; k < groups; k++) order.add(k);
    java.util.Collections.shuffle(order, rnd);
    int taken = 0;
    for (int k : order) {                              // one from each range (as many ranges as there are removals)
      if (taken >= removals) break;
      List<Integer> mem = members.get(k);
      int pick = mem.get(rnd.nextInt(mem.size()));
      keep[pick] = false;
      taken++;
    }
    if (taken < removals) {                            // the rest from anywhere that is still kept
      List<Integer> rest = new ArrayList<>();
      for (int i = 0; i < m; i++) if (keep[i]) rest.add(i);
      java.util.Collections.shuffle(rest, rnd);
      for (int i = 0; taken < removals; i++, taken++) keep[rest.get(i)] = false;
    }
    return keep;
  }

  private static int[] positions(boolean[] keep) {
    int c = 0;
    for (boolean b : keep) if (b) c++;
    int[] out = new int[c];
    int j = 0;
    for (int i = 0; i < keep.length; i++) if (keep[i]) out[j++] = i + 1;
    return out;
  }

  /**
   * One annealing run: start from a random removal that follows the spread rule, swap a kept match with a removed
   * one (a swap that would break the rule is not allowed), cool down. Energy = odds kept.
   * With anneal == false it is only the random removal (used when annealing keeps giving the same answer).
   */
  private static boolean[] anneal(double[] odds, int[] g, int groups, int target, double sigma, Random rnd, boolean anneal) {
    int m = odds.length;
    boolean[] keep = spreadKeep(g, groups, target, rnd);
    if (!anneal) return keep;
    int removals = m - target;
    int[] kept = new int[target], gone = new int[removals];
    int a = 0, b = 0;
    for (int i = 0; i < m; i++) { if (keep[i]) kept[a++] = i; else gone[b++] = i; }
    int[] c = new int[groups];                         // removals per range
    for (int x : gone) c[g[x]]++;
    final boolean atLeastOne = removals >= groups;
    final int steps = 3000;
    double t0 = 1.5 * sigma, t1 = 0.35 * sigma;
    for (int s = 0; s < steps; s++) {
      double t = t0 * Math.pow(t1 / t0, s / (double) (steps - 1));
      int i = rnd.nextInt(target), j = rnd.nextInt(removals);
      int back = g[gone[j]], out = g[kept[i]];         // gone[j] returns to the bet, kept[i] is removed
      if (back != out) {
        if (atLeastOne ? c[back] <= 1 : c[out] >= 1) continue;
      }
      double dE = odds[gone[j]] - odds[kept[i]];       // keep the other one: energy changes by its odds minus the old one's
      if (dE <= 0 || rnd.nextDouble() < Math.exp(-dE / t)) {
        int x = kept[i]; kept[i] = gone[j]; gone[j] = x;
        c[back]--; c[out]++;
      }
    }
    boolean[] res = new boolean[m];
    for (int k : kept) res[k] = true;
    return res;
  }

  /** C(m, k), stopped at cap + 1 so it never overflows. */
  static long combinations(int m, int k, long cap) {
    k = Math.min(k, m - k);
    double c = 1;
    for (int i = 1; i <= k; i++) { c = c * (m - k + i) / i; if (c > cap) return cap + 1; }
    return Math.round(c);
  }

  /**
   * All bets of an arrangement over the chosen versions, version after version, group after group.
   * Each bet is the list of positions (1-based, in the slip of all selected matches) it keeps.
   */
  public static List<int[]> bets(Plan plan, List<int[]> versions) {
    List<int[]> out = new ArrayList<>();
    for (int[] v : versions) {
      for (int g = 0; g < plan.bets; g++) {
        int[] keepIdx = plan.keepOf(g);
        int[] keep = new int[keepIdx.length];
        for (int i = 0; i < keepIdx.length; i++) keep[i] = v[keepIdx[i] - 1];
        out.add(keep);
      }
    }
    return out;
  }

  /** The arrangements whose pool is complete with this many matches. */
  public static boolean complete(Plan plan, int matches) { return matches >= plan.pool; }
}
