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
 *   9/21/21    keep 9 of 21, 21 bets          (scraper table)
 *   7/32/64    keep 7 of 32, 64 bets          (scraper table)
 *   8/40/180   keep 8 of 40, 180 bets         (scraper table)
 *   9/49/112   keep 9 of 49, 112 bets         (scraper table)
 *   14/49/147  keep 14 of 49, 147 bets        (basketball 49: 7 groups of 7, 7 triples, 21-row table)
 */
public final class Arrangements {

  // ---- tables (groups separated by ';', numbers by ' ') ------------------------------------
  private static final String T21 =
      "3 4 5 8 10 13 15 18 21;5 6 7 9 12 14 17 19 20;1 2 5 10 13 14 15 18 19;1 3 6 8 11 13 15 16 21;1 4 7 8"
    + " 10 12 17 18 21;2 3 7 9 11 14 16 19 20;2 4 6 9 11 12 16 17 20;1 3 4 5 8 13 15 18 21;2 3 7 10 12 14 1"
    + "7 19 20;3 4 6 9 13 14 15 18 19;1 5 6 10 11 13 15 16 21;2 4 5 6 8 12 17 18 21;1 2 7 9 11 14 16 19 20;"
    + "7 8 9 10 11 12 16 17 20;3 4 5 8 10 15 16 19 20;5 6 7 9 11 13 14 18 21;1 2 5 10 11 13 15 19 20;1 3 6 "
    + "8 12 16 17 19 20;1 4 7 8 10 14 15 16 21;2 3 7 9 11 12 13 17 18;2 4 6 9 12 14 17 18 21";
  private static final String T32 =
      "1 3 5 7 8 12 16;2 3 4 7 9 11 14;2 7 8 10 13 15 16;2 4 5 6 7 10 11;2 4 9 12 13 14 16;1 4 5 8 12 14 15"
    + ";1 4 8 10 11 13 16;3 5 7 9 10 14 15;5 6 9 10 14 16 19;2 6 8 11 15 16 21;1 5 7 9 12 13 27;1 2 6 13 14"
    + " 15 30;3 5 11 13 15 16 29;3 8 10 11 12 14 31;5 9 11 12 15 16 22;4 6 7 9 10 13 18;3 4 6 14 15 22 27;3"
    + " 6 8 12 15 25 31;7 11 12 13 14 26 32;1 3 6 11 13 24 30;1 2 3 9 16 19 25;1 9 10 11 12 21 24;2 5 8 13 "
    + "14 17 20;2 3 4 10 12 23 32;4 6 12 16 18 24 28;3 6 7 16 22 23 31;2 7 12 15 18 19 21;6 8 9 11 20 23 32"
    + ";1 4 7 16 17 19 26;1 2 6 10 23 25 28;1 3 8 10 22 27 28;1 7 11 15 20 28 32;8 9 13 19 26 28 31;4 5 13 "
    + "19 22 30 32;4 5 8 17 21 25 28;7 8 14 19 24 25 29;1 2 9 17 27 29 31;10 13 15 23 24 26 27;6 12 13 21 2"
    + "2 25 29;6 8 9 17 18 26 30;2 3 20 21 26 28 29;10 12 17 20 22 29 30;9 15 18 20 24 25 31;1 5 18 23 24 2"
    + "9 32;4 11 17 18 19 24 29;2 5 22 24 25 26 30;14 16 18 20 21 23 30;10 14 17 20 24 27 28;11 21 23 25 26"
    + " 27 29;3 17 18 21 26 27 32;5 17 23 28 29 30 31;14 18 21 23 28 30 31;7 24 26 28 29 30 32;4 20 22 23 2"
    + "6 29 31;16 20 25 27 29 30 32;15 17 19 20 21 31 32;18 19 20 22 25 26 28;19 20 21 22 23 24 27;17 21 22"
    + " 24 26 31 32;18 20 25 26 27 30 31;18 19 22 27 29 31 32;17 18 22 23 25 28 32;19 21 27 28 30 31 32;17 "
    + "19 23 24 25 27 30";
  private static final String T40 =
      "10 12 22 25 26 36 37 38;6 10 19 23 24 25 34 36;1 5 17 19 22 24 25 33;10 15 24 28 29 30 34 35;2 6 10 "
    + "18 20 24 31 34;2 17 20 23 29 30 34 35;5 15 17 18 24 26 30 31;10 11 13 18 21 28 30 37;1 8 9 12 17 20 "
    + "32 35;3 5 7 30 31 35 36 39;4 6 18 19 27 29 30 37;2 10 12 14 22 28 29 33;5 6 10 12 13 16 37 38;1 5 10"
    + " 11 23 27 34 36;9 15 17 21 23 28 29 38;6 20 22 23 26 30 33 39;13 19 30 32 34 37 38 40;5 14 24 27 31 "
    + "33 39 40;1 5 13 14 15 18 24 27;2 5 6 8 17 28 38 40;5 6 9 10 21 23 27 35;1 4 5 12 13 22 26 34;9 10 11"
    + " 13 16 17 19 40;7 8 10 11 13 14 33 35;1 2 3 11 13 29 31 36;6 7 18 23 25 28 32 38;2 4 8 13 18 22 23 3"
    + "9;3 13 15 16 17 22 27 28;2 4 8 11 21 24 37 39;6 7 13 17 21 24 30 36;5 6 10 11 14 16 38 39;1 4 6 8 21"
    + " 22 24 33;5 9 13 15 19 25 30 32;7 12 14 15 16 20 24 25;2 4 11 17 21 29 35 40;5 15 16 18 25 27 37 40;"
    + "19 20 24 26 27 32 34 37;5 8 11 17 18 29 32 37;12 15 22 23 29 36 37 39;2 4 7 12 23 24 37 40;2 8 19 22"
    + " 25 31 37 39;9 22 23 28 30 33 37 40;1 3 5 14 24 35 37 38;7 10 27 28 34 37 39 40;3 4 8 15 18 23 25 32"
    + ";4 5 10 18 20 25 28 32;5 7 19 21 31 33 36 39;1 2 9 12 16 18 22 30;1 4 7 9 11 20 23 38;3 4 18 24 31 3"
    + "2 38 40;2 6 9 15 21 26 35 39;3 8 13 23 26 28 30 31;4 5 12 17 20 30 36 38;4 11 25 26 27 31 33 38;12 1"
    + "3 14 17 23 25 35 39;1 2 7 13 32 35 36 37;4 5 9 12 19 23 24 35;3 6 7 8 15 29 36 37;3 8 18 22 24 27 28"
    + " 36;1 2 6 9 19 25 30 40;9 14 16 28 30 32 36 39;9 16 21 24 26 36 37 40;9 14 20 21 22 31 32 36;6 14 16"
    + " 18 28 33 35 40;10 18 19 21 30 34 38 39;7 18 21 22 26 27 29 32;3 17 19 20 21 27 31 39;3 4 14 20 21 2"
    + "5 35 37;3 7 8 9 11 15 19 35;8 15 16 17 22 33 34 38;1 8 10 17 21 25 26 38;4 14 17 26 27 29 33 36;1 3 "
    + "6 20 27 30 32 39;7 13 15 18 20 29 33 38;4 13 24 28 32 33 34 39;6 9 17 20 24 27 37 38;8 10 14 23 31 3"
    + "2 35 40;9 11 12 25 27 29 31 39;1 17 18 23 27 33 36 40;1 6 7 16 18 26 31 34;5 12 15 27 28 31 35 37;13"
    + " 16 19 21 22 26 29 38;3 4 9 14 17 22 29 37;4 11 15 21 24 30 32 33;4 6 8 10 15 19 27 36;6 8 12 14 26 "
    + "32 37 39;1 8 13 14 28 31 34 37;6 11 13 17 22 27 35 40;2 12 14 15 26 27 34 38;12 14 15 19 21 31 33 34"
    + ";2 13 25 27 28 33 36 38;2 3 6 12 15 16 18 21;3 4 6 13 17 22 25 34;2 5 11 16 26 32 34 36;2 7 8 12 26 "
    + "27 33 40;2 5 6 11 19 22 23 33;1 5 8 20 21 22 28 29;16 17 19 20 23 28 31 37;1 4 16 29 30 31 34 35;3 7"
    + " 10 11 14 23 27 29;1 16 19 24 25 27 29 31;2 7 22 25 27 28 30 35;10 12 17 30 31 32 33 40;1 11 12 15 2"
    + "3 35 37 38;2 8 14 15 20 25 27 30;12 13 21 23 24 27 29 32;6 9 23 28 29 32 33 34;4 6 9 11 12 18 31 36;"
    + "1 3 10 20 22 26 38 40;8 13 16 20 23 24 26 40;2 10 11 17 19 26 31 32;11 14 15 20 22 30 36 40;4 5 8 9 "
    + "15 16 33 34;2 3 10 18 24 33 35 39;4 8 9 10 13 19 27 32;2 5 14 19 22 29 32 38;7 9 12 20 21 25 34 40;1"
    + " 11 13 18 25 30 39 40;2 4 7 13 14 16 20 23;1 16 21 23 26 27 32 35;5 9 12 13 18 20 29 39;2 3 12 13 31"
    + " 32 33 38;4 5 11 21 28 38 39 40;6 13 15 20 26 29 39 40;1 3 6 14 25 28 32 40;2 4 10 15 20 34 39 40;15"
    + " 21 22 23 25 31 34 40;8 9 16 21 27 30 38 40;2 7 14 17 18 19 21 37;5 8 13 20 25 31 35 38;2 5 16 20 21"
    + " 28 32 36;2 3 9 11 24 25 34 38;8 10 16 20 25 29 33 36;3 11 12 19 20 22 24 32;1 6 7 10 12 22 24 31;3 "
    + "4 10 12 16 19 21 28;1 2 9 14 18 29 34 38;6 11 16 20 23 31 36 39;6 8 11 14 24 28 29 38;3 5 8 18 23 26"
    + " 30 34;8 9 22 24 35 36 38 39;1 2 3 5 10 15 21 23;3 9 14 17 18 24 26 39;7 18 21 22 31 35 36 38;1 2 15"
    + " 17 24 32 36 40;1 8 12 18 19 28 36 39;4 10 25 26 29 35 36 40;11 12 24 25 26 28 29 30;3 11 16 23 26 3"
    + "0 33 37;3 7 9 10 17 27 34 39;7 16 23 24 25 29 38 39;1 7 9 11 15 19 26 28;10 15 22 26 32 35 37 39;3 5"
    + " 7 22 29 32 34 40;7 9 10 13 15 18 33 36;1 15 16 19 33 35 38 39;2 4 5 7 16 27 30 37;11 18 20 22 27 28"
    + " 34 35;3 13 20 21 33 34 36 37;3 14 19 23 27 30 36 38;4 6 7 15 30 31 32 38;6 7 8 12 17 30 34 35;5 7 8"
    + " 19 26 29 31 40;3 8 11 12 16 17 34 36;11 14 18 19 20 26 33 35;1 8 12 21 29 30 33 39;3 6 13 16 19 29 "
    + "35 40;5 7 10 14 17 21 24 30;6 11 13 14 21 25 34 37;1 4 7 14 17 26 28 39;4 9 10 14 16 22 30 31;1 9 10"
    + " 20 29 31 33 37;4 19 25 26 28 34 35 36;1 4 15 17 23 28 31 37;3 7 12 19 20 28 33 40;2 9 13 24 26 28 3"
    + "1 35;3 5 6 9 25 26 33 37;12 14 18 19 23 34 36 40;16 17 18 25 32 33 35 37;7 11 16 17 22 25 32 39";
  private static final String T49 =
      "5 8 10 21 22 24 25 29 46;1 2 3 9 15 18 22 23 29;1 4 9 10 12 21 23 24 46;3 4 5 8 11 12 15 25 46;2 4 6"
    + " 8 10 12 13 22 29;3 6 11 13 15 18 21 23 24;1 2 5 6 9 11 13 18 25;2 10 11 15 19 20 22 23 47;1 12 14 1"
    + "6 18 19 22 25 27;1 2 6 14 15 18 20 23 44;6 7 10 11 12 15 27 44 47;2 6 10 16 17 19 21 22 44;7 12 17 1"
    + "8 20 21 23 25 27;1 7 11 14 16 17 21 25 47;3 4 9 15 17 20 36 38 48;5 6 7 11 14 17 19 20 40;3 4 6 10 1"
    + "4 19 23 36 48;9 10 11 13 15 23 38 40 48;4 7 8 10 17 20 21 23 38;3 5 8 11 13 19 21 36 40;5 6 7 8 9 13"
    + " 14 15 21;2 3 7 9 19 21 26 32 43;2 4 7 12 15 16 17 20 24;3 4 9 12 15 22 32 33 43;3 19 20 21 22 24 26"
    + " 31 33;2 5 7 9 17 21 22 25 33;5 15 16 20 24 25 31 32 43;4 5 12 16 17 19 25 26 31;1 2 9 13 18 19 31 3"
    + "9 45;4 7 8 14 19 20 24 39 49;1 8 9 14 23 31 42 45 49;2 7 13 18 23 24 25 42 45;2 4 9 11 19 23 28 39 4"
    + "2;1 7 11 14 20 24 25 28 31;4 8 11 13 18 20 25 28 49;3 5 6 9 13 26 33 37 45;8 12 14 16 17 27 37 39 45"
    + ";2 5 8 9 14 26 27 33 42;2 3 6 9 12 13 17 22 42;2 6 10 11 33 37 39 42 45;5 8 10 11 12 16 17 22 26;3 1"
    + "0 11 13 14 16 22 27 39;1 4 7 14 16 18 24 48 49;3 7 13 35 41 43 45 47 48;5 13 14 17 18 24 45 47 49;1 "
    + "3 4 5 16 17 34 43 49;1 5 7 10 17 22 24 35 48;3 10 13 14 18 22 34 41 43;4 10 16 22 34 35 41 45 47;6 8"
    + " 12 14 25 29 35 38 41;1 6 16 18 19 24 35 36 37;3 12 14 16 24 25 33 36 38;1 3 8 25 29 30 33 37 41;3 6"
    + " 19 20 29 32 33 35 38;1 12 14 18 20 30 32 36 37;8 16 18 19 20 24 30 32 41;10 12 15 18 28 34 37 40 44"
    + ";4 9 13 16 37 40 42 47 49;10 12 16 18 30 34 36 47 49;9 13 15 18 26 28 30 36 44;19 28 30 32 34 36 37 "
    + "40 42;4 9 10 12 13 19 26 32 47;4 15 16 19 26 32 42 44 49;5 16 22 23 28 31 38 39 44;13 16 25 26 27 31"
    + " 34 41 48;5 19 22 28 29 34 41 44 48;13 19 23 24 26 28 29 38 39;16 19 22 27 29 30 31 38 40;5 13 24 25"
    + " 26 30 40 44 48;23 24 25 27 30 34 39 40 41;5 6 15 20 32 33 39 42 43;11 18 26 30 32 33 46 48 49;5 6 1"
    + "1 15 30 34 40 42 48;1 18 20 34 39 40 42 43 46;15 26 27 32 33 34 35 40 43;1 5 6 18 27 30 35 46 49;1 1"
    + "1 20 26 27 35 39 48 49;2 3 10 28 31 35 37 42 46;2 25 27 34 35 40 41 43 45;20 28 34 37 38 41 42 43 46"
    + ";3 10 15 20 27 28 31 38 40;2 10 20 25 35 36 38 44 46;15 27 34 36 37 40 42 44 45;3 15 25 31 36 41 43 "
    + "44 45;6 12 29 31 36 39 43 44 47;28 30 32 36 41 43 45 46 48;6 8 30 31 32 41 44 47 49;2 8 12 28 29 31 "
    + "39 48 49;8 12 17 36 40 43 44 45 49;2 6 17 28 30 40 46 47 48;2 17 29 32 39 40 41 45 46;26 29 30 35 37"
    + " 38 43 44 47;9 21 28 33 37 41 43 46 49;9 11 21 35 38 41 44 47 48;11 26 29 30 31 33 38 46 48;11 14 28"
    + " 30 34 35 37 43 48;14 31 33 34 41 44 46 47 49;9 14 21 26 28 29 31 34 49;29 31 33 37 38 39 40 41 49;4"
    + " 22 27 32 36 38 40 46 47;21 27 29 32 33 36 37 41 45;4 21 31 35 37 39 45 47 49;21 33 38 39 40 42 44 4"
    + "5 46;4 22 29 35 36 41 42 44 47;22 27 31 32 35 42 44 46 49;23 29 33 37 42 43 46 47 48;7 26 28 29 33 3"
    + "4 35 38 45;26 30 32 37 38 45 46 47 48;7 23 27 28 30 32 42 43 46;29 30 32 33 35 36 39 42 48;7 27 28 3"
    + "4 36 37 39 45 47;23 26 27 34 35 36 38 39 43";
  private static final String T14 =
      "1 2 3 4 5 8 11 12 13 15 16 17 18 20;1 2 3 4 5 6 7 8 10 11 12 16 20 21;1 3 4 5 6 8 9 10 11 12 13 19 2"
    + "0 21;1 3 4 5 7 8 9 10 11 13 15 17 18 21;1 3 5 6 7 9 10 11 13 17 18 19 20 21;1 2 5 8 9 10 11 13 15 16"
    + " 18 19 20 21;1 2 5 6 7 9 10 12 14 15 16 17 19 21;1 2 3 4 6 9 12 13 14 15 16 17 18 20;1 2 3 4 5 6 7 8"
    + " 9 10 12 14 18 21;2 3 4 6 7 9 10 11 12 14 15 16 18 19;2 3 4 6 7 10 12 13 14 15 16 17 18 21;2 6 7 8 9"
    + " 10 11 12 14 16 17 18 19 20;1 5 8 9 10 11 13 14 15 17 18 19 20 21;3 4 6 8 9 11 12 13 14 15 16 18 19 "
    + "21;1 2 5 7 9 10 11 12 13 16 17 18 19 20;4 5 6 7 8 9 11 12 13 14 15 16 20 21;3 5 6 7 8 10 11 12 14 15"
    + " 16 17 19 20;1 2 4 5 6 7 8 9 14 15 17 18 19 20;1 2 3 4 6 8 12 13 14 15 17 19 20 21;2 3 4 5 7 8 13 14"
    + " 16 17 18 19 20 21;1 2 3 4 7 10 11 13 14 15 16 17 19 21";

  // The 7 triples of basketball groups, and the 7 groups of 7 (groups are numbered 1 to 7).
  private static final int[][] TRIPLES = {
    {1, 2, 5}, {1, 3, 6}, {1, 4, 7}, {2, 3, 7}, {2, 4, 6}, {3, 4, 5}, {5, 6, 7}
  };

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

  /** Basketball 49: 7 triples x 21 table rows. Each triple joins 3 groups of 7 into 21 positions; each row keeps 14 of the 21. */
  private static int[][] basketball() {
    int[][] rows = parse(T14);
    int[][] out = new int[TRIPLES.length * rows.length][];
    int n = 0;
    for (int[] tr : TRIPLES) {
      int[] pos = new int[21];
      int c = 0;
      for (int g : tr) for (int k = 1; k <= 7; k++) pos[c++] = (g - 1) * 7 + k;   // the 21 slip positions of this triple
      for (int[] row : rows) {
        int[] keep = new int[row.length];
        for (int i = 0; i < row.length; i++) keep[i] = pos[row[i] - 1];
        java.util.Arrays.sort(keep);
        out[n++] = keep;
      }
    }
    return out;
  }

  public static final Plan[] ALL = {
    new Plan("9/21/21", 21, 9, parse(T21)),
    new Plan("7/32/64", 32, 7, parse(T32)),
    new Plan("8/40/180", 40, 8, parse(T40)),
    new Plan("9/49/112", 49, 9, parse(T49)),
    new Plan("14/49/147", 49, 14, basketball())
  };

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
