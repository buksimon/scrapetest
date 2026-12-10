package com.babayaga.scrapetest;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * BABAYAGA.
 *
 * SportyBet runs HIDDEN in a web view (www.sportybet.com/ng/m/). BABAYAGA draws its own screens on top:
 *
 *   1. Login. SportyBet loads. Logged in -> straight to the Command screen. Not logged in -> the BABAYAGA popup asks for
 *      the number and password, types them into SportyBet's own login box and presses Login. They are saved on the
 *      phone, so next time it logs in silently.
 *   2. Command screen. Balance, stake, time frame, odds selection, sport buttons, bet counter, arrangements.
 *
 * The work on the SportyBet pages is done by assets/engine.js (built from the scraper v5.12.0). It talks to this class
 * through the bridge BYJ: log(text), event(json), match(id, json). A match is read by the engine, simulated here
 * (Football.java / Basketball.java) and the answer goes back with BY.pickResult(id, pick).
 *
 * Files: MainActivity.java, Football.java, Basketball.java, Arrangements.java, AndroidManifest.xml and in
 * app/src/main/assets: engine.js, babayaga_wordmark.png, babayaga_bg.gif.
 */
public class MainActivity extends Activity {

  private static final String HOME_URL = "https://www.sportybet.com/ng/m/";
  private static final String SETTING_URL = "https://www.sportybet.com/ng/m/me/setting";
  private static final String FOOTBALL_URL = "https://www.sportybet.com/ng/m/sport/football/today/?source=home&sort=0";
  private static final String VFOOTBALL_URL = "https://www.sportybet.com/ng/m/sport/vFootball/today/?source=home&sort=0";
  private static final String BASKETBALL_URL = "https://www.sportybet.com/ng/m/sport/basketball/today/?source=home&sort=0";

  private static final long SEED = 2026L;          // the simulators give the same answer for the same match data
  private static final int RANGE_COUNT = 8;         // 1.15-1.24 ... 1.85-1.94

  private static final int BLACK = 0xFF000000;
  private static final int GREEN = 0xFF39FF6B;
  private static final int GREEN_HINT = 0x9939FF6B;
  private static final int GREEN_DIM = 0xFF8FBF9A;
  private static final int RED = 0xFFFF5252;
  private static final int WHITE = 0xFFFFFFFF;
  private static final int PANEL = 0xFF0B0B0B;

  private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

  // ------------------------------------------------------------------ page scripts (login)
  // All scripts return a plain string. They only use selectors seen in the saved SportyBet pages.

  private static final String JS_TAP =
      "function tap(e){['mousedown','mouseup','click'].forEach(function(t){"
      + "e.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,view:window}));});}";

  /** popup = the SportyBet login box is open, out = logged out, in = logged in, wait = not drawn yet. */
  private static final String JS_STATE =
      "(function(){"
      + "if(document.querySelector('[data-op=login-phone] input'))return 'popup';"
      + "if(document.querySelector('[data-op=nav-login]'))return 'out';"
      + "if(document.querySelector('.mobile-navbar'))return 'in';"
      + "return 'wait';})()";

  /** Opens the SportyBet login box (presses Log in) unless it is already open. */
  private static final String JS_OPEN =
      "(function(){" + JS_TAP
      + "if(document.querySelector('[data-op=login-phone] input'))return 'open';"
      + "var b=document.querySelector('[data-op=nav-login]');"
      + "if(!b)return 'nobtn';"
      + "tap(b);return 'clicked';})()";

  private static final String JS_FIELDS =
      "(function(){"
      + "var a=document.querySelector('[data-op=login-phone] input[type=tel]');"
      + "var b=document.querySelector('[data-op=login-pswd] input[type=password]');"
      + "return (a&&b)?'yes':'no';})()";

  /** First half of the fill script; the two quoted values follow, then JS_FILL_B. */
  private static final String JS_FILL_A =
      "(function(p,w){"
      + "function setv(el,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');"
      + "el.focus();d.set.call(el,v);"
      + "el.dispatchEvent(new Event('input',{bubbles:true}));"
      + "el.dispatchEvent(new Event('change',{bubbles:true}));"
      + "el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));"
      + "el.blur();}"
      + "var ph=document.querySelector('[data-op=login-phone] input[type=tel]');"
      + "var pw=document.querySelector('[data-op=login-pswd] input[type=password]');"
      + "if(!ph||!pw)return 'missing';"
      + "setv(ph,p);setv(pw,w);return 'ok';})(";
  private static final String JS_FILL_B = ")";

  /** on = the Login button of the SportyBet box is enabled. */
  private static final String JS_BTN =
      "(function(){var b=document.querySelector('[data-op=login-btn]');"
      + "return (b&&!b.disabled&&!b.classList.contains('is-disabled'))?'on':'off';})()";

  private static final String JS_CLICK =
      "(function(){" + JS_TAP
      + "var b=document.querySelector('[data-op=login-btn]');"
      + "if(!b)return 'nobtn';tap(b);return 'ok';})()";

  /** in = logged in, err:text = SportyBet showed an error under the number or password. */
  private static final String JS_RESULT =
      "(function(){"
      + "var e1=document.querySelector('[data-op=login-phone-err]');"
      + "var e2=document.querySelector('[data-op=login-pswd-err]');"
      + "var t=(((e1&&e1.innerText)||'')+' '+((e2&&e2.innerText)||'')).trim();"
      + "if(t)return 'err:'+t;"
      + "if(document.querySelector('[data-op=login-phone] input'))return 'wait';"
      + "if(document.querySelector('[data-op=nav-login]'))return 'out';"
      + "if(document.querySelector('.mobile-navbar'))return 'in';"
      + "return 'wait';})()";

  private static final String JS_CLOSE =
      "(function(){" + JS_TAP
      + "var c=document.querySelector('[data-op=login-popup-close-button]');"
      + "if(c)tap(c);return 'ok';})()";

  /** Balance text and the number on the slip, read from whatever SportyBet page is open. */
  private static final String JS_POLL =
      "(function(){try{if(!window.BY)return '';"
      + "return JSON.stringify({b:BY.balance(),c:BY.slipCountRaw()});}catch(e){return '';}})()";

  // ------------------------------------------------------------------ state

  private interface Done { void run(String result); }
  private interface Choice { void pick(int index); }
  private interface Names { void run(List<String> names); }

  /** One selection the app put on the slip (to know its odds when the arrangement removes matches). */
  private static final class PickRec {
    final String home, away;
    final double odds;
    PickRec(String h, String a, double o) { home = h; away = a; odds = o; }
  }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private SharedPreferences prefs;
  private WebView web;
  private FrameLayout shell;

  // login popup
  private FrameLayout overlay;
  private ImageView bgView;
  private EditText phoneField;
  private EditText passField;
  private TextView errView;
  private TextView closeView;
  private Button loginBtn;
  private LinearLayout busyRow;
  private TextView busyText;

  // command screen
  private FrameLayout cmd;
  private TextView floatB;
  private TextView balanceView;
  private TextView countView;
  private TextView frameInfo;
  private TextView rangeInfo;
  private TextView statusView;
  private TextView logView;
  private EditText stakeField;
  private EditText fromField;
  private EditText toField;
  private EditText dayField;
  private Button btnDefault;
  private Button btnRange;
  private Button btnFootball;
  private Button btnVFootball;
  private Button btnBasketball;
  private Button btnContinue;
  private Button btnStop;
  private Button btnClear;
  private Button btnSite;
  private Button btnSet;
  private final Button[] arrBtns = new Button[Arrangements.ALL.length];
  private final boolean[] rangePick = new boolean[RANGE_COUNT];
  private boolean rangeMode = false;

  // login state
  private boolean dead = false;
  private boolean pollOn = false;
  private boolean loggingIn = false;
  private boolean loggedIn = false;
  private boolean formUp = false;
  private boolean autoTried = false;
  private boolean dismissed = false;
  private boolean bgLoaded = false;
  private int outCount = 0;
  private int inCount = 0;

  // work state
  private boolean busy = false;            // a walk, a stake change, a slip job or R is running
  private boolean walkActive = false;
  private boolean rActive = false;
  private boolean tickOn = false;
  private String walkSport = null;
  private long walkFrom = 0;
  private long walkTo = 0;
  private volatile double[] walkRanges = null;
  private int restarts = 0;
  private int slipCount = 0;
  private final List<PickRec> picks = new ArrayList<>();
  private final Set<String> handled = new HashSet<>();
  private Runnable afterLoad;              // runs once, after the next page has loaded and the engine is in
  private Runnable stakeNext;
  private Names namesCb;
  private String appliedStake = "";
  private String engineSrc;
  private final List<String> logLines = new ArrayList<>();

  // ------------------------------------------------------------------ life cycle

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (getActionBar() != null) getActionBar().hide();
    if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(BLACK);
    prefs = getSharedPreferences("babayaga", Context.MODE_PRIVATE);

    shell = new FrameLayout(this);
    shell.setBackgroundColor(BLACK);
    shell.setKeepScreenOn(true);                 // a walk needs the screen on

    // the SportyBet page: full size, always drawn, always underneath
    web = new WebView(this);
    setupWebView();
    shell.addView(web, new FrameLayout.LayoutParams(MATCH, MATCH));

    buildCommand();
    shell.addView(cmd, new FrameLayout.LayoutParams(MATCH, MATCH));

    buildOverlay();
    shell.addView(overlay, new FrameLayout.LayoutParams(MATCH, MATCH));

    // the way back from the SportyBet page itself
    floatB = new TextView(this);
    floatB.setText("B");
    floatB.setTextColor(BLACK);
    floatB.setTextSize(22f);
    floatB.setTypeface(Typeface.DEFAULT_BOLD);
    floatB.setGravity(Gravity.CENTER);
    GradientDrawable fg = new GradientDrawable();
    fg.setShape(GradientDrawable.RECTANGLE);
    fg.setColor(GREEN);
    fg.setCornerRadius(dp(26));
    floatB.setBackground(fg);
    floatB.setVisibility(View.GONE);
    floatB.setOnClickListener(v -> backToApp());
    FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM | Gravity.END);
    flp.bottomMargin = dp(90);
    flp.rightMargin = dp(14);
    shell.addView(floatB, flp);

    setContentView(shell);
    showBusy("Opening SportyBet...");
    web.loadUrl(HOME_URL);
  }

  @Override
  protected void onPause() {
    super.onPause();
    try { CookieManager.getInstance().flush(); } catch (Throwable t) { /* ignore */ }
  }

  @Override
  protected void onDestroy() {
    dead = true;
    ui.removeCallbacksAndMessages(null);
    if (web != null) {
      web.stopLoading();
      web.destroy();
    }
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (overlay.getVisibility() == View.VISIBLE) {
      if (!loggingIn && formUp) super.onBackPressed();   // on the form: leave the app; while busy: ignore
      return;
    }
    if (floatB.getVisibility() == View.VISIBLE) {          // looking at the SportyBet page itself
      if (web.canGoBack()) web.goBack();
      else backToApp();
      return;
    }
    if (busy) {
      status("Work is running. Press Stop first.");
      return;
    }
    super.onBackPressed();
  }

  // ------------------------------------------------------------------ the SportyBet page

  private void setupWebView() {
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setDatabaseEnabled(true);
    s.setLoadWithOverviewMode(true);
    s.setSupportMultipleWindows(false);
    // SportyBet checks for an app web view: present the page as the phone's normal Chrome.
    try {
      String ua = WebSettings.getDefaultUserAgent(this);
      s.setUserAgentString(ua.replace("; wv", "").replace(" Version/4.0", ""));
    } catch (Throwable t) { /* keep the default */ }

    CookieManager cm = CookieManager.getInstance();
    cm.setAcceptCookie(true);
    if (Build.VERSION.SDK_INT >= 21) cm.setAcceptThirdPartyCookies(web, true);

    web.setBackgroundColor(BLACK);
    web.addJavascriptInterface(new Bridge(), "BYJ");
    web.setWebViewClient(new WebViewClient() {
      @Override
      public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        String sc = r.getUrl().getScheme();
        return sc != null && !sc.equals("http") && !sc.equals("https");
      }

      @Override
      public void onPageFinished(WebView v, String url) {
        pageFinished(url);
      }
    });
  }

  /** Every SportyBet page that finishes loading gets the engine, then whatever was waiting for it. */
  private void pageFinished(String url) {
    if (dead) return;
    if (url == null || !url.contains("sportybet.com")) return;
    injectEngine(ok -> {
      if (dead) return;
      startPolling();
      if (!ok) {
        if (afterLoad != null) {
          afterLoad = null;
          failWork("engine.js is missing from the app (assets)");
        }
        return;
      }
      if (afterLoad != null) {
        final Runnable r = afterLoad;
        afterLoad = null;
        ui.postDelayed(r, 900);
      } else if (walkActive && restarts < 8) {
        // the page was reloaded under a running walk: start it again, it skips what it already did
        restarts++;
        ui.postDelayed(() -> { if (walkActive) runWalk(); }, 1500);
      }
    });
  }

  private interface Flag { void run(boolean ok); }

  private void injectEngine(final Flag d) {
    if (engineSrc == null) engineSrc = readAsset("engine.js");
    if (engineSrc == null || engineSrc.length() < 1000) { d.run(false); return; }
    web.evaluateJavascript(engineSrc, v -> d.run(true));
  }

  private String readAsset(String name) {
    try {
      InputStream in = getAssets().open(name);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[16384];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      in.close();
      return out.toString("UTF-8");
    } catch (Throwable t) {
      return null;
    }
  }

  // ------------------------------------------------------------------ the bridge (the engine calls these)

  private final class Bridge {
    @JavascriptInterface
    public void log(final String text) {
      ui.post(() -> { if (!dead) status(text); });
    }

    @JavascriptInterface
    public void event(final String json) {
      ui.post(() -> { if (!dead) onEvent(json); });
    }

    /** A match was read. Simulate it off the main thread, then answer the page. */
    @JavascriptInterface
    public void match(final String id, final String json) {
      final String sport = walkSport;
      final double[] ranges = walkRanges;
      Thread t = new Thread(() -> {
        String out;
        try {
          out = simulate(sport, json, ranges);
        } catch (Throwable e) {
          out = "{\"ok\":false,\"reason\":" + JSONObject.quote("Simulator error: " + e) + "}";
        }
        final String answer = out;
        ui.post(() -> {
          if (dead) return;
          web.evaluateJavascript("(function(){try{BY.pickResult(" + JSONObject.quote(id) + "," + answer
              + ");}catch(e){}return 'ok';})()", v -> { });
        });
      }, "babayaga-simulator");
      t.start();
    }
  }

  /** The simulators. Returns the pick as JSON for the page. */
  private static String simulate(String sport, String matchJson, double[] ranges) throws Exception {
    JSONObject m = new JSONObject(matchJson);
    JSONObject r = new JSONObject();
    if ("basketball".equals(sport)) {
      Basketball.Pick p = Basketball.run(m, ranges, SEED);
      r.put("ok", p.ok);
      r.put("reason", p.reason == null ? "" : p.reason);
      if (p.ok) {
        r.put("market", p.market);
        r.put("side", p.side);
        r.put("line", p.line);
        r.put("odds", p.odds);
        r.put("pct", p.pct);
      }
      r.put("home", p.home);
      r.put("away", p.away);
    } else {
      Football.Pick p = Football.run(m, "vfootball".equals(sport), ranges, SEED);
      r.put("ok", p.ok);
      r.put("reason", p.reason == null ? "" : p.reason);
      if (p.ok) {
        r.put("market", p.market);
        r.put("side", p.side);
        r.put("line", p.line);
        r.put("odds", p.odds);
      }
      r.put("home", p.home);
      r.put("away", p.away);
    }
    return r.toString();
  }

  // ------------------------------------------------------------------ events from the engine

  private void onEvent(String json) {
    try {
      JSONObject e = new JSONObject(json);
      String t = e.optString("t");
      if (t.equals("added")) {
        picks.add(new PickRec(e.optString("home"), e.optString("away"), e.optDouble("odds", 0)));
        slipCount = e.optInt("count", slipCount + 1);
        refreshUi();
      } else if (t.equals("handled")) {
        handled.add(e.optString("id"));
      } else if (t.equals("walkDone")) {
        onWalkDone(e);
      } else if (t.equals("stakeDone")) {
        onStakeDone(e);
      } else if (t.equals("slipNames")) {
        onSlipNames(e);
      } else if (t.equals("slipCleared")) {
        picks.clear();
        handled.clear();
        slipCount = e.optInt("count", 0);
        busy = false;
        status(slipCount == 0 ? "The slip is empty." : "Slip cleared except " + slipCount + " that would not go.");
        refreshUi();
      } else if (t.equals("rDone")) {
        rActive = false;
        busy = false;
        status(e.optString("msg", "R finished."));
        refreshUi();
      }
    } catch (Throwable ex) {
      // an event that cannot be read is ignored
    }
  }

  private void onWalkDone(JSONObject e) {
    walkActive = false;
    busy = false;
    slipCount = e.optInt("count", slipCount);
    String end = e.optString("end", "");
    status("Finished (" + end + "). Added " + e.optInt("added") + ", skipped " + e.optInt("skipped")
        + ". On the slip: " + slipCount);
    refreshUi();
    boolean bad = end.startsWith("error") || end.contains("did not load") || end.contains("could not open");
    if (bad || end.equals("stopped")) return;
    if (slipCount < Arrangements.SMALLEST) {
      sheet("Only " + slipCount + " on the slip",
          "The smallest arrangement needs " + Arrangements.SMALLEST + ". Keep adding matches, or drop everything?",
          null, new String[] {"Continue", "Drop all"}, i -> {
            if (i == 0) onContinue(); else clearAll();
          });
    }
  }

  // ------------------------------------------------------------------ Command screen: actions

  private static String listUrl(String sport) {
    if ("vfootball".equals(sport)) return VFOOTBALL_URL;
    if ("basketball".equals(sport)) return BASKETBALL_URL;
    return FOOTBALL_URL;
  }

  /** From and to, in milliseconds: hours from now (plus whole days). Null when the boxes are not right. */
  private long[] frame() {
    try {
      double f = Double.parseDouble(fromField.getText().toString().trim());
      double t = Double.parseDouble(toField.getText().toString().trim());
      String ds = dayField.getText().toString().trim();
      int d = ds.length() == 0 ? 0 : Integer.parseInt(ds);
      if (f < 0 || t <= f || d < 0 || d > 30 || t > 720) return null;
      long base = now() + d * 86400000L;
      return new long[] {base + (long) (f * 3600000.0), base + (long) (t * 3600000.0)};
    } catch (Exception e) {
      return null;
    }
  }

  private void updateFrameInfo() {
    if (frameInfo == null) return;
    long[] f = frame();
    if (f == null) {
      frameInfo.setText("From must be smaller than To");
      frameInfo.setTextColor(RED);
      return;
    }
    SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM HH:mm", Locale.US);
    frameInfo.setText(fmt.format(new Date(f[0])) + "  to  " + fmt.format(new Date(f[1])));
    frameInfo.setTextColor(GREEN_DIM);
  }

  private static String digits(EditText e) {
    return e.getText().toString().replaceAll("[^0-9]", "");
  }

  private void saveInputs() {
    prefs.edit().putString("stake", stakeField.getText().toString())
        .putString("from", fromField.getText().toString())
        .putString("to", toField.getText().toString()).apply();
  }

  private void onSet() {
    if (busy) return;
    String d = digits(stakeField);
    if (d.length() == 0 || Long.parseLong(d.length() > 12 ? d.substring(0, 12) : d) <= 0) {
      status("Type the stake first.");
      return;
    }
    saveInputs();
    applyStake(d, () -> { busy = false; refreshUi(); });
  }

  /** Opens SportyBet's Settings page and sets My Stakes > Default Stake. Then runs next. */
  private void applyStake(final String amount, final Runnable next) {
    busy = true;
    refreshUi();
    stakeNext = next;
    appliedTry = amount;
    status("Setting the Default Stake to " + amount + "...");
    afterLoad = () -> js("(function(){try{BY.setDefaultStake(" + JSONObject.quote(amount) + ");}catch(e){}return 'ok';})()",
        r -> { });
    web.loadUrl(SETTING_URL);
    ui.postDelayed(stakeTimeout, 60000);
  }

  private String appliedTry = "";
  private final Runnable stakeTimeout = () -> {
    if (stakeNext != null) {
      Runnable n = stakeNext;
      stakeNext = null;
      status("The Default Stake did not answer. Carrying on.");
      n.run();
    }
  };

  private void onStakeDone(JSONObject e) {
    ui.removeCallbacks(stakeTimeout);
    boolean ok = e.optBoolean("ok");
    if (ok) appliedStake = appliedTry;
    status(ok ? "Default Stake is " + appliedTry : "Default Stake not set: " + e.optString("msg"));
    Runnable n = stakeNext;
    stakeNext = null;
    if (n != null) n.run();
  }

  /** Football, vFootball or Basketball button. */
  private void startSport(String sport) {
    if (busy) return;
    long[] f = frame();
    if (f == null) {
      status("Check the time frame: From must be smaller than To.");
      return;
    }
    saveInputs();
    walkSport = sport;
    walkFrom = f[0];
    walkTo = f[1];
    String d = digits(stakeField);
    if (d.length() > 0 && !d.equals(appliedStake)) applyStake(d, this::beginWalk);
    else beginWalk();
  }

  /** Continue: the frame grows by its own width and the walk goes on where it stopped. */
  private void onContinue() {
    if (busy || walkSport == null) return;
    long width = Math.max(walkTo - walkFrom, 3600000L);
    walkTo += width;
    SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM HH:mm", Locale.US);
    status("Continuing until " + fmt.format(new Date(walkTo)));
    beginWalk();
  }

  private void beginWalk() {
    walkRanges = activeRanges();
    walkActive = true;
    busy = true;
    restarts = 0;
    refreshUi();
    status("Opening the " + walkSport + " list...");
    afterLoad = this::runWalk;
    web.loadUrl(listUrl(walkSport));
  }

  private void runWalk() {
    if (!walkActive || dead) return;
    try {
      JSONObject cfg = new JSONObject();
      cfg.put("sport", walkSport);
      cfg.put("from", walkFrom);
      cfg.put("to", walkTo);
      cfg.put("listUrl", listUrl(walkSport));
      JSONArray h = new JSONArray();
      for (String id : handled) h.put(id);
      cfg.put("handled", h);
      js("(function(){try{BY.walk(" + cfg.toString() + ");}catch(e){}return 'ok';})()", r -> { });
    } catch (Exception e) {
      failWork("Could not start: " + e);
    }
  }

  private void failWork(String msg) {
    walkActive = false;
    rActive = false;
    busy = false;
    status(msg);
    refreshUi();
  }

  private void onStop() {
    if (!busy) return;
    status("Stopping...");
    js("(function(){try{if(window.BY){BY.stop();BY.rStopNow();}}catch(e){}return 'ok';})()", r -> { });
    ui.postDelayed(() -> {            // the page did not answer: reset by hand
      if (busy && stakeNext == null) {
        walkActive = false;
        rActive = false;
        busy = false;
        namesCb = null;
        status("Stopped.");
        refreshUi();
      }
    }, 20000);
  }

  private void clearAll() {
    if (busy) return;
    busy = true;
    refreshUi();
    status("Clearing the slip...");
    js("(function(){try{BY.clearSlip();}catch(e){}return 'ok';})()", r -> { });
  }

  // ---- arrangements

  private void onArrangement(final Arrangements.Plan plan) {
    if (busy) return;
    final int m = slipCount;
    if (m < plan.pool) return;
    sheet(plan.code, m + " matches on the slip", null,
        new String[] {"Full game alone", "Follow arrangement", "Cancel"}, i -> {
          if (i == 0) {
            readNames(names -> confirmStart(buildSingle(names), 1,
                "1 bet with all " + names.size() + " matches together"));
          } else if (i == 1) {
            if (m == plan.pool) readNames(names -> followArrangement(plan, names, 1));
            else askVersions(plan, m);
          }
        });
  }

  private void askVersions(final Arrangements.Plan plan, final int m) {
    final EditText n = makeField("How many?", InputType.TYPE_CLASS_NUMBER);
    n.setText("1");
    n.setSelection(1);
    LinearLayout box = makePillBox(16, 16);
    box.addView(n, new LinearLayout.LayoutParams(0, WRAP, 1f));
    sheet(plan.code + ": " + m + " matches",
        "The slip is between totals. Each version drops " + (m - plan.pool)
            + " random matches to reach " + plan.pool + ". How many different versions?",
        box, new String[] {"OK", "Cancel"}, i -> {
          if (i != 0) return;
          int v = 1;
          try { v = Integer.parseInt(n.getText().toString().trim()); } catch (Exception e) { v = 1; }
          final int versions = Math.max(1, Math.min(v, 200));
          readNames(names -> followArrangement(plan, names, versions));
        });
  }

  /** Reads the names on the slip from the page (opens the slip), then runs cb. */
  private void readNames(Names cb) {
    namesCb = cb;
    busy = true;
    refreshUi();
    status("Reading the slip...");
    js("(function(){try{BY.readSlip();}catch(e){}return 'ok';})()", r -> { });
    ui.postDelayed(() -> {
      if (namesCb == cb) {
        namesCb = null;
        busy = false;
        status("The slip could not be read.");
        refreshUi();
      }
    }, 30000);
  }

  private void onSlipNames(JSONObject e) {
    Names cb = namesCb;
    namesCb = null;
    busy = false;
    List<String> names = new ArrayList<>();
    JSONArray a = e.optJSONArray("names");
    if (a != null) for (int i = 0; i < a.length(); i++) names.add(a.optString(i));
    refreshUi();
    if (cb == null) return;
    if (names.isEmpty()) {
      status("The slip shows no matches.");
      return;
    }
    slipCount = names.size();
    refreshUi();
    cb.run(names);
  }

  private JSONObject buildSingle(List<String> names) {
    try {
      JSONObject st = baseState(names);
      JSONArray one = new JSONArray();
      for (int i = 1; i <= names.size(); i++) one.put(i);
      st.put("bets", new JSONArray().put(one));
      st.put("total", 1);
      st.put("single", true);
      return st;
    } catch (Exception e) {
      return null;
    }
  }

  private JSONObject baseState(List<String> names) throws Exception {
    JSONObject st = new JSONObject();
    st.put("pool", names.size());
    st.put("names", new JSONArray(names));
    st.put("done", 0);
    st.put("step", 0);
    st.put("code", "");
    st.put("stake", digits(stakeField));
    st.put("single", false);
    return st;
  }

  private void followArrangement(Arrangements.Plan plan, List<String> names, int versions) {
    int m = names.size();
    if (m < plan.pool) {
      status("The slip shows " + m + " matches. " + plan.code + " needs " + plan.pool + ".");
      return;
    }
    try {
      double[] odds = oddsFor(names);
      List<int[]> vers = Arrangements.versions(odds, plan.pool, versions, System.currentTimeMillis());
      List<int[]> bets = Arrangements.bets(plan, vers);
      JSONObject st = baseState(names);
      JSONArray all = new JSONArray();
      for (int[] b : bets) {
        JSONArray one = new JSONArray();
        for (int p : b) one.put(p);
        all.put(one);
      }
      st.put("bets", all);
      st.put("total", bets.size());
      String what = bets.size() + " bets" + (vers.size() > 1
          ? " (" + vers.size() + " versions x " + plan.bets + ")" : " (" + plan.code + ")");
      confirmStart(st, bets.size(), what);
    } catch (Exception e) {
      status("Could not build the bets: " + e);
    }
  }

  private void confirmStart(final JSONObject state, int total, String what) {
    if (state == null) {
      status("Could not build the bet.");
      return;
    }
    String stake = digits(stakeField);
    sheet("Place " + what + "?",
        stake.length() > 0 ? "Stake NGN " + stake + " each." : "The stake on the slip is used.",
        null, new String[] {"Place the bets", "Cancel"}, i -> {
          if (i == 0) startR(state);
        });
  }

  private void startR(JSONObject state) {
    busy = true;
    rActive = true;
    refreshUi();
    status("Placing the bets...");
    js("(function(){try{BY.rStart(" + state.toString() + ");}catch(e){}return 'ok';})()", r -> { });
  }

  /** The odds of each slip row, top to bottom, from the picks the app made. */
  private double[] oddsFor(List<String> names) {
    int n = names.size();
    double[] o = new double[n];
    boolean[] used = new boolean[picks.size()];
    boolean[] known = new boolean[n];
    double sum = 0;
    int cnt = 0;
    for (int i = 0; i < n; i++) {
      String nm = names.get(i).toLowerCase(Locale.ROOT);
      int hit = -1;
      for (int j = 0; j < picks.size() && hit < 0; j++) {
        if (used[j]) continue;
        PickRec p = picks.get(j);
        if (p.home.length() > 0 && p.away.length() > 0
            && nm.contains(p.home.toLowerCase(Locale.ROOT)) && nm.contains(p.away.toLowerCase(Locale.ROOT))) hit = j;
      }
      for (int j = 0; j < picks.size() && hit < 0; j++) {
        if (used[j]) continue;
        PickRec p = picks.get(j);
        if ((p.home.length() > 0 && nm.contains(p.home.toLowerCase(Locale.ROOT)))
            || (p.away.length() > 0 && nm.contains(p.away.toLowerCase(Locale.ROOT)))) hit = j;
      }
      if (hit >= 0) {
        used[hit] = true;
        o[i] = picks.get(hit).odds;
        known[i] = true;
        sum += o[i];
        cnt++;
      }
    }
    double mean = cnt > 0 ? sum / cnt : 1.40;
    for (int i = 0; i < n; i++) if (!known[i]) o[i] = mean;
    return o;
  }

  // ---- odds selection

  private static double rangeLo(int i) { return Math.round((1.15 + 0.10 * i) * 100.0) / 100.0; }
  private static double rangeHi(int i) { return Math.round((1.24 + 0.10 * i) * 100.0) / 100.0; }
  private static String rangeText(int i) {
    return String.format(Locale.US, "%.2f-%.2f", rangeLo(i), rangeHi(i));
  }

  /** null = the locked rules. Otherwise the chosen ranges as lo, hi, lo, hi ... */
  private double[] activeRanges() {
    if (!rangeMode) return null;
    int c = 0;
    for (boolean b : rangePick) if (b) c++;
    if (c == 0) return null;
    double[] r = new double[c * 2];
    int k = 0;
    for (int i = 0; i < RANGE_COUNT; i++) {
      if (rangePick[i]) { r[k++] = rangeLo(i); r[k++] = rangeHi(i); }
    }
    return r;
  }

  private void showRangeList() {
    final CheckBox[] boxes = new CheckBox[RANGE_COUNT];
    LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    for (int i = 0; i < RANGE_COUNT; i++) {
      CheckBox c = new CheckBox(this);
      c.setText(rangeText(i));
      c.setTextColor(WHITE);
      c.setTextSize(19f);
      c.setChecked(rangePick[i]);
      if (Build.VERSION.SDK_INT >= 21) c.setButtonTintList(ColorStateList.valueOf(GREEN));
      c.setPadding(dp(8), dp(8), dp(8), dp(8));
      boxes[i] = c;
      list.addView(c, new LinearLayout.LayoutParams(MATCH, WRAP));
    }
    ScrollView sv = new ScrollView(this);
    sv.addView(list, new ViewGroup.LayoutParams(MATCH, WRAP));
    sheet("Odds ranges", "Pick one or more.", sv, new String[] {"OK"}, i -> {
      boolean any = false;
      for (int k = 0; k < RANGE_COUNT; k++) {
        rangePick[k] = boxes[k].isChecked();
        any |= rangePick[k];
      }
      rangeMode = any;
      refreshOddsUi();
    });
  }

  private void refreshOddsUi() {
    stylePill(btnDefault, !rangeMode);
    stylePill(btnRange, rangeMode);
    if (rangeMode) {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < RANGE_COUNT; i++) {
        if (rangePick[i]) { if (sb.length() > 0) sb.append("   "); sb.append(rangeText(i)); }
      }
      rangeInfo.setText(sb.toString());
    } else {
      rangeInfo.setText("Locked rules");
    }
  }

  // ---- site view and the status loop

  private void showSite() {
    cmd.setVisibility(View.GONE);
    floatB.setVisibility(View.VISIBLE);
  }

  private void backToApp() {
    floatB.setVisibility(View.GONE);
    if (loggedIn) {
      showCommand();
    } else {
      dismissed = false;
      autoTried = false;
      outCount = 0;
      inCount = 0;
      showBusy("Checking SportyBet...");
      startPolling();
    }
  }

  private void status(String msg) {
    if (msg == null) return;
    String t = msg.trim();
    if (t.length() == 0) return;
    if (statusView != null) {
      if (statusView.getText().length() > 0) {
        logLines.add(statusView.getText().toString());
        while (logLines.size() > 6) logLines.remove(0);
        StringBuilder sb = new StringBuilder();
        for (String s : logLines) { if (sb.length() > 0) sb.append('\n'); sb.append(s); }
        logView.setText(sb.toString());
      }
      statusView.setText(t);
    }
  }

  private void tick() {
    if (dead || !tickOn) return;
    web.evaluateJavascript(JS_POLL, v -> {
      if (dead) return;
      try {
        String s = unq(v);
        if (s.length() > 0) {
          JSONObject o = new JSONObject(s);
          String b = o.optString("b", "");
          if (b.length() > 0) balanceView.setText(b);
          int c = o.optInt("c", -1);
          if (c >= 0 && c != slipCount) {
            slipCount = c;
            if (c == 0 && !busy) { picks.clear(); handled.clear(); }
            refreshUi();
          }
        }
      } catch (Throwable e) { /* the page is changing: try again later */ }
    });
    ui.postDelayed(this::tick, 4000);
  }

  private void refreshUi() {
    if (cmd == null) return;
    boolean idle = !busy;
    look(btnFootball, idle);
    look(btnVFootball, idle);
    look(btnBasketball, idle);
    look(btnContinue, idle && walkSport != null);
    look(btnClear, idle && slipCount > 0);
    look(btnSet, idle);
    for (int i = 0; i < arrBtns.length; i++) {
      look(arrBtns[i], idle && Arrangements.complete(Arrangements.ALL[i], slipCount));
    }
    btnStop.setVisibility(busy ? View.VISIBLE : View.GONE);
    countView.setText(String.valueOf(slipCount));
  }

  private static void look(View v, boolean on) {
    v.setEnabled(on);
    v.setAlpha(on ? 1f : 0.35f);
  }

  // ------------------------------------------------------------------ login state watch

  private void startPolling() {
    if (pollOn || loggingIn || loggedIn || dead) return;
    if (formUp) return;                                      // the popup is up: nothing to watch
    pollOn = true;
    ui.postDelayed(() -> pollOnce(), 800);
  }

  private void pollOnce() {
    if (dead || !pollOn) return;
    js(JS_STATE, r -> {
      if (dead || !pollOn) return;
      handleState(r);
      if (pollOn) ui.postDelayed(() -> pollOnce(), 1000);
    });
  }

  private void handleState(String s) {
    if (s.equals("in")) {
      outCount = 0;
      if (++inCount >= 3) {          // logged in, steady for 3 looks
        pollOn = false;
        onLoggedIn();
      }
      return;
    }
    inCount = 0;
    if (s.equals("out") || s.equals("popup")) {
      if (++outCount >= 2) {         // logged out, steady for 2 looks
        pollOn = false;
        onLoggedOut();
      }
      return;
    }
    outCount = 0;                    // page not drawn yet
  }

  private void onLoggedOut() {
    if (dismissed) return;
    String ph = prefs.getString("phone", "");
    String pw = prefs.getString("pass", "");
    if (!autoTried && ph.length() > 0 && pw.length() > 0) {
      autoTried = true;
      startLogin(ph, pw);            // saved: log in without asking
    } else {
      showForm(null);
    }
  }

  private void onLoggedIn() {
    loggedIn = true;
    loggingIn = false;
    pollOn = false;
    hideOverlay();
    showCommand();
  }

  private void showCommand() {
    hideKb();
    floatB.setVisibility(View.GONE);
    cmd.setVisibility(View.VISIBLE);
    updateFrameInfo();
    refreshUi();
    if (!tickOn) {
      tickOn = true;
      ui.postDelayed(this::tick, 1500);
    }
  }

  // ------------------------------------------------------------------ the login, step by step

  private void startLogin(final String phone, final String pass) {
    loggingIn = true;
    pollOn = false;
    showBusy("Logging in...");
    final String ph = normPhone(phone);

    js(JS_OPEN, r1 -> {
      if (r1.equals("nobtn")) { fail("SportyBet login button not found"); return; }
      waitFor(JS_FIELDS, new String[] {"yes"}, now() + 8000, r2 -> {
        if (!r2.startsWith("yes")) { fail("SportyBet login box did not open"); return; }
        String fill = JS_FILL_A + JSONObject.quote(ph) + "," + JSONObject.quote(pass) + JS_FILL_B;
        js(fill, r3 -> {
          if (!r3.equals("ok")) { fail("Could not fill the SportyBet login box"); return; }
          waitFor(JS_BTN, new String[] {"on"}, now() + 6000, r4 -> {
            if (!r4.startsWith("on")) { fail("SportyBet did not accept the number or password format"); return; }
            js(JS_CLICK, r5 -> {
              if (!r5.equals("ok")) { fail("SportyBet Login button not found"); return; }
              waitFor(JS_RESULT, new String[] {"in", "err:"}, now() + 25000, r6 -> {
                if (r6.startsWith("in")) success(phone, pass);
                else if (r6.startsWith("err:")) fail(r6.substring(4));
                else fail("SportyBet did not log in. Check the number and password.");
              });
            });
          });
        });
      });
    });
  }

  private void success(String phone, String pass) {
    prefs.edit().putString("phone", phone).putString("pass", pass).apply();
    onLoggedIn();
  }

  private void fail(String msg) {
    loggingIn = false;
    pollOn = false;
    js(JS_CLOSE, r -> { /* closes SportyBet's own box so the page is clean */ });
    showForm(msg);
  }

  private void js(String code, Done d) {
    if (dead) return;
    web.evaluateJavascript(code, v -> {
      if (!dead) d.run(unq(v));
    });
  }

  /** Runs code every 300 ms until its answer starts with one of stops, or the deadline passes. */
  private void waitFor(final String code, final String[] stops, final long deadline, final Done d) {
    js(code, r -> {
      for (String st : stops) {
        if (r.startsWith(st)) { d.run(r); return; }
      }
      if (now() > deadline) d.run("timeout:" + r);
      else ui.postDelayed(() -> waitFor(code, stops, deadline, d), 300);
    });
  }

  private static long now() {
    return System.currentTimeMillis();
  }

  private static String unq(String v) {
    if (v == null) return "";
    try {
      Object o = new JSONTokener(v).nextValue();
      return (o == null || o == JSONObject.NULL) ? "" : String.valueOf(o);
    } catch (Exception e) {
      return v;
    }
  }

  /** SportyBet adds +234 itself: keep only the 10 digits (drops +234, 234 and a leading 0). */
  private static String normPhone(String s) {
    String d = s.replaceAll("[^0-9]", "");
    if (d.startsWith("234") && d.length() > 10) d = d.substring(3);
    while (d.startsWith("0")) d = d.substring(1);
    return d;
  }

  // ------------------------------------------------------------------ the BABAYAGA popup (login)

  private void buildOverlay() {
    overlay = new FrameLayout(this);
    overlay.setBackgroundColor(BLACK);
    overlay.setClickable(true);               // the page underneath gets no touches
    overlay.setVisibility(View.GONE);

    bgView = new ImageView(this);
    bgView.setScaleType(ImageView.ScaleType.FIT_CENTER);
    overlay.addView(bgView, new FrameLayout.LayoutParams(MATCH, MATCH));
    View dim = new View(this);
    dim.setBackgroundColor(0xB3000000);
    overlay.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

    ScrollView sv = new ScrollView(this);
    sv.setFillViewport(true);
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setGravity(Gravity.CENTER);
    col.setPadding(dp(24), dp(48), dp(24), dp(24));
    sv.addView(col, new ViewGroup.LayoutParams(MATCH, MATCH));
    overlay.addView(sv, new FrameLayout.LayoutParams(MATCH, MATCH));

    // the wordmark
    Bitmap wm = loadAssetBitmap("babayaga_wordmark.png", 1100);
    if (wm != null) {
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(wm);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(60));
      lp.bottomMargin = dp(28);
      col.addView(iv, lp);
    } else {
      TextView t = new TextView(this);
      t.setText("BABAYAGA");
      t.setTextColor(GREEN);
      t.setTextSize(30f);
      t.setGravity(Gravity.CENTER);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
      lp.bottomMargin = dp(28);
      col.addView(t, lp);
    }

    TextView title = new TextView(this);
    title.setText("SportyBet login");
    title.setTextColor(GREEN);
    title.setTextSize(22f);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
    tlp.bottomMargin = dp(20);
    col.addView(title, tlp);

    // mobile number: +234 then the number
    LinearLayout phoneBox = makePillBox(30, 22);
    TextView prefix = new TextView(this);
    prefix.setText("+234");
    prefix.setTextColor(GREEN);
    prefix.setTextSize(18f);
    prefix.setTypeface(Typeface.DEFAULT_BOLD);
    prefix.setPadding(0, 0, dp(10), 0);
    phoneBox.addView(prefix, new LinearLayout.LayoutParams(WRAP, WRAP));
    phoneField = makeField("Mobile Number", InputType.TYPE_CLASS_PHONE);
    phoneBox.addView(phoneField, new LinearLayout.LayoutParams(0, WRAP, 1f));
    col.addView(phoneBox, fieldParams());

    // password
    LinearLayout passBox = makePillBox(30, 22);
    passField = makeField("Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    passField.setImeOptions(EditorInfo.IME_ACTION_DONE);
    passField.setOnEditorActionListener((v, id, ev) -> {
      loginBtn.performClick();
      return true;
    });
    passBox.addView(passField, new LinearLayout.LayoutParams(0, WRAP, 1f));
    col.addView(passBox, fieldParams());

    // what went wrong (hidden until needed)
    errView = new TextView(this);
    errView.setTextColor(RED);
    errView.setTextSize(15f);
    errView.setGravity(Gravity.CENTER);
    errView.setVisibility(View.GONE);
    LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
    elp.bottomMargin = dp(14);
    col.addView(errView, elp);

    loginBtn = makePill("Login", 20f, 64, v -> onLoginTapped());
    col.addView(loginBtn, new LinearLayout.LayoutParams(MATCH, WRAP));

    // shown instead of the button while the app logs in
    busyRow = new LinearLayout(this);
    busyRow.setOrientation(LinearLayout.HORIZONTAL);
    busyRow.setGravity(Gravity.CENTER);
    busyRow.setVisibility(View.GONE);
    ProgressBar pb = new ProgressBar(this);
    if (Build.VERSION.SDK_INT >= 21) pb.setIndeterminateTintList(ColorStateList.valueOf(GREEN));
    busyRow.addView(pb, new LinearLayout.LayoutParams(dp(32), dp(32)));
    busyText = new TextView(this);
    busyText.setTextColor(GREEN);
    busyText.setTextSize(18f);
    busyText.setPadding(dp(14), 0, 0, 0);
    busyRow.addView(busyText, new LinearLayout.LayoutParams(WRAP, WRAP));
    col.addView(busyRow, new LinearLayout.LayoutParams(MATCH, dp(64)));

    // close (top right): shows the SportyBet page itself, without logging in
    closeView = new TextView(this);
    closeView.setText("X");
    closeView.setTextColor(GREEN);
    closeView.setTextSize(24f);
    closeView.setTypeface(Typeface.DEFAULT_BOLD);
    closeView.setGravity(Gravity.CENTER);
    closeView.setOnClickListener(v -> {
      dismissed = true;
      hideOverlay();
      floatB.setVisibility(View.VISIBLE);
    });
    FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.END);
    clp.topMargin = dp(8);
    clp.rightMargin = dp(8);
    overlay.addView(closeView, clp);
  }

  private void onLoginTapped() {
    String ph = phoneField.getText().toString().trim();
    String pw = passField.getText().toString();
    if (normPhone(ph).length() == 0 || pw.length() == 0) {
      errView.setText("Enter the mobile number and password");
      errView.setVisibility(View.VISIBLE);
      return;
    }
    hideKb();
    startLogin(ph, pw);
  }

  private void showForm(String err) {
    loggingIn = false;
    formUp = true;
    if (phoneField.getText().length() == 0) phoneField.setText(prefs.getString("phone", ""));
    if (passField.getText().length() == 0) passField.setText(prefs.getString("pass", ""));
    if (err != null && err.length() > 0) {
      errView.setText(err);
      errView.setVisibility(View.VISIBLE);
    } else {
      errView.setVisibility(View.GONE);
    }
    busyRow.setVisibility(View.GONE);
    loginBtn.setVisibility(View.VISIBLE);
    phoneField.setEnabled(true);
    passField.setEnabled(true);
    closeView.setVisibility(View.VISIBLE);
    showOverlay();
  }

  private void showBusy(String msg) {
    formUp = false;
    hideKb();
    errView.setVisibility(View.GONE);
    loginBtn.setVisibility(View.GONE);
    busyText.setText(msg);
    busyRow.setVisibility(View.VISIBLE);
    phoneField.setEnabled(false);
    passField.setEnabled(false);
    closeView.setVisibility(View.GONE);
    showOverlay();
  }

  private void showOverlay() {
    if (!bgLoaded) {
      loadBackground();
      bgLoaded = true;
    }
    overlay.setVisibility(View.VISIBLE);
  }

  private void hideOverlay() {
    formUp = false;
    hideKb();
    overlay.setVisibility(View.GONE);
    bgView.setImageDrawable(null);            // stop the animation while the page is shown
    bgLoaded = false;
  }

  private void hideKb() {
    try {
      InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
      View f = getCurrentFocus();
      if (im != null && f != null) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
    } catch (Throwable t) { /* ignore */ }
  }

  // ------------------------------------------------------------------ the Command screen

  private void buildCommand() {
    cmd = new FrameLayout(this);
    cmd.setBackgroundColor(BLACK);
    cmd.setClickable(true);                   // the page underneath gets no touches
    cmd.setVisibility(View.GONE);

    ScrollView sv = new ScrollView(this);
    sv.setFillViewport(true);
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setPadding(dp(16), dp(18), dp(16), dp(24));
    sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));
    cmd.addView(sv, new FrameLayout.LayoutParams(MATCH, MATCH));

    // top: wordmark left, balance right
    LinearLayout top = new LinearLayout(this);
    top.setOrientation(LinearLayout.HORIZONTAL);
    top.setGravity(Gravity.CENTER_VERTICAL);
    Bitmap wm = loadAssetBitmap("babayaga_wordmark.png", 700);
    if (wm != null) {
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(wm);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(ImageView.ScaleType.FIT_START);
      top.addView(iv, new LinearLayout.LayoutParams(0, dp(30), 1f));
    } else {
      TextView t = new TextView(this);
      t.setText("BABAYAGA");
      t.setTextColor(GREEN);
      t.setTextSize(22f);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      top.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));
    }
    balanceView = new TextView(this);
    balanceView.setText("NGN --");
    balanceView.setTextColor(GREEN);
    balanceView.setTextSize(19f);
    balanceView.setTypeface(Typeface.DEFAULT_BOLD);
    balanceView.setGravity(Gravity.END);
    top.addView(balanceView, new LinearLayout.LayoutParams(WRAP, WRAP));
    col.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

    // stake
    col.addView(sectionLabel("Stake (NGN)"));
    LinearLayout stakeRow = new LinearLayout(this);
    stakeRow.setOrientation(LinearLayout.HORIZONTAL);
    stakeRow.setGravity(Gravity.CENTER_VERTICAL);
    stakeField = makeField("Stake", InputType.TYPE_CLASS_NUMBER);
    stakeField.setText(prefs.getString("stake", ""));
    LinearLayout stakeBox = makePillBox(26, 18);
    stakeBox.addView(stakeField, new LinearLayout.LayoutParams(0, WRAP, 1f));
    stakeRow.addView(stakeBox, new LinearLayout.LayoutParams(0, dp(52), 1f));
    btnSet = makePill("Set", 17f, 52, v -> onSet());
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(84), dp(52));
    slp.leftMargin = dp(10);
    stakeRow.addView(btnSet, slp);
    col.addView(stakeRow, new LinearLayout.LayoutParams(MATCH, WRAP));

    // time frame
    col.addView(sectionLabel("Time frame (hours from now)"));
    LinearLayout frameRow = new LinearLayout(this);
    frameRow.setOrientation(LinearLayout.HORIZONTAL);
    frameRow.setGravity(Gravity.CENTER_VERTICAL);
    fromField = makeField("0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    fromField.setText(prefs.getString("from", "3"));
    toField = makeField("0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    toField.setText(prefs.getString("to", "6"));
    dayField = makeField("0", InputType.TYPE_CLASS_NUMBER);
    dayField.setText("0");
    frameRow.addView(smallLabel("From"));
    frameRow.addView(smallBox(fromField), smallBoxParams(66));
    frameRow.addView(smallLabel("To"));
    frameRow.addView(smallBox(toField), smallBoxParams(66));
    frameRow.addView(smallLabel("Days +"));
    frameRow.addView(smallBox(dayField), smallBoxParams(52));
    col.addView(frameRow, new LinearLayout.LayoutParams(MATCH, WRAP));
    frameInfo = new TextView(this);
    frameInfo.setTextColor(GREEN_DIM);
    frameInfo.setTextSize(14f);
    frameInfo.setPadding(dp(4), dp(6), 0, 0);
    col.addView(frameInfo, new LinearLayout.LayoutParams(MATCH, WRAP));
    TextWatcher w = new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void afterTextChanged(Editable s) { updateFrameInfo(); }
    };
    fromField.addTextChangedListener(w);
    toField.addTextChangedListener(w);
    dayField.addTextChangedListener(w);

    // sports
    col.addView(sectionLabel("Sport"));
    LinearLayout sports = new LinearLayout(this);
    sports.setOrientation(LinearLayout.HORIZONTAL);
    btnFootball = makePill("Football", 15f, 54, v -> startSport("football"));
    btnVFootball = makePill("vFootball", 15f, 54, v -> startSport("vfootball"));
    btnBasketball = makePill("Basketball", 15f, 54, v -> startSport("basketball"));
    sports.addView(btnFootball, weightParams(0));
    sports.addView(btnVFootball, weightParams(6));
    sports.addView(btnBasketball, weightParams(6));
    col.addView(sports, new LinearLayout.LayoutParams(MATCH, WRAP));

    // odds
    col.addView(sectionLabel("Odds selection"));
    LinearLayout odds = new LinearLayout(this);
    odds.setOrientation(LinearLayout.HORIZONTAL);
    btnDefault = makePill("Default", 16f, 50, v -> { rangeMode = false; refreshOddsUi(); });
    btnRange = makePill("Range", 16f, 50, v -> showRangeList());
    odds.addView(btnDefault, weightParams(0));
    odds.addView(btnRange, weightParams(6));
    col.addView(odds, new LinearLayout.LayoutParams(MATCH, WRAP));
    rangeInfo = new TextView(this);
    rangeInfo.setTextColor(GREEN_DIM);
    rangeInfo.setTextSize(14f);
    rangeInfo.setPadding(dp(4), dp(6), 0, 0);
    col.addView(rangeInfo, new LinearLayout.LayoutParams(MATCH, WRAP));
    refreshOddsUi();

    // counter, continue, stop
    LinearLayout cnt = new LinearLayout(this);
    cnt.setOrientation(LinearLayout.HORIZONTAL);
    cnt.setGravity(Gravity.CENTER_VERTICAL);
    TextView cl = new TextView(this);
    cl.setText("Bets");
    cl.setTextColor(GREEN);
    cl.setTextSize(16f);
    cnt.addView(cl, new LinearLayout.LayoutParams(WRAP, WRAP));
    countView = new TextView(this);
    countView.setText("0");
    countView.setTextColor(WHITE);
    countView.setTextSize(38f);
    countView.setTypeface(Typeface.DEFAULT_BOLD);
    countView.setPadding(dp(12), 0, dp(12), 0);
    cnt.addView(countView, new LinearLayout.LayoutParams(0, WRAP, 1f));
    btnContinue = makePill("Continue", 16f, 50, v -> onContinue());
    cnt.addView(btnContinue, new LinearLayout.LayoutParams(dp(112), dp(50)));
    btnStop = makePill("Stop", 16f, 50, v -> onStop());
    btnStop.setTextColor(RED);
    LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(dp(80), dp(50));
    stp.leftMargin = dp(8);
    cnt.addView(btnStop, stp);
    LinearLayout.LayoutParams cntp = new LinearLayout.LayoutParams(MATCH, WRAP);
    cntp.topMargin = dp(18);
    col.addView(cnt, cntp);

    // arrangements
    col.addView(sectionLabel("Arrangements"));
    LinearLayout arr1 = new LinearLayout(this);
    arr1.setOrientation(LinearLayout.HORIZONTAL);
    LinearLayout arr2 = new LinearLayout(this);
    arr2.setOrientation(LinearLayout.HORIZONTAL);
    for (int i = 0; i < Arrangements.ALL.length; i++) {
      final Arrangements.Plan plan = Arrangements.ALL[i];
      Button b = makePill(plan.code, 15f, 50, v -> onArrangement(plan));
      arrBtns[i] = b;
      LinearLayout row = i < 3 ? arr1 : arr2;
      row.addView(b, weightParams(i == 0 || i == 3 ? 0 : 6));
    }
    col.addView(arr1, new LinearLayout.LayoutParams(MATCH, WRAP));
    LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(MATCH, WRAP);
    a2.topMargin = dp(8);
    col.addView(arr2, a2);

    // clear / site
    LinearLayout tools = new LinearLayout(this);
    tools.setOrientation(LinearLayout.HORIZONTAL);
    btnClear = makePill("Clear slip", 15f, 46, v -> {
      if (busy) return;
      sheet("Drop all " + slipCount + " matches?", null, null, new String[] {"Drop all", "Cancel"}, i -> {
        if (i == 0) clearAll();
      });
    });
    btnSite = makePill("SportyBet", 15f, 46, v -> showSite());
    tools.addView(btnClear, weightParams(0));
    tools.addView(btnSite, weightParams(8));
    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(MATCH, WRAP);
    tp.topMargin = dp(18);
    col.addView(tools, tp);

    // what is happening
    statusView = new TextView(this);
    statusView.setTextColor(GREEN);
    statusView.setTextSize(16f);
    statusView.setPadding(dp(2), dp(18), dp(2), dp(4));
    col.addView(statusView, new LinearLayout.LayoutParams(MATCH, WRAP));
    logView = new TextView(this);
    logView.setTextColor(0xFF6E8F78);
    logView.setTextSize(12f);
    logView.setTypeface(Typeface.MONOSPACE);
    logView.setPadding(dp(2), 0, dp(2), 0);
    col.addView(logView, new LinearLayout.LayoutParams(MATCH, WRAP));
  }

  private LinearLayout.LayoutParams weightParams(int leftMarginDp) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1f);
    lp.leftMargin = dp(leftMarginDp);
    return lp;
  }

  private LinearLayout.LayoutParams smallBoxParams(int widthDp) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(widthDp), dp(46));
    lp.rightMargin = dp(6);
    return lp;
  }

  private TextView sectionLabel(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(GREEN);
    t.setTextSize(14f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setPadding(dp(4), dp(18), 0, dp(6));
    return t;
  }

  private TextView smallLabel(String text) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(WHITE);
    t.setTextSize(15f);
    t.setPadding(dp(4), 0, dp(6), 0);
    return t;
  }

  private LinearLayout smallBox(EditText e) {
    LinearLayout b = makePillBox(23, 8);
    e.setGravity(Gravity.CENTER);
    b.addView(e, new LinearLayout.LayoutParams(0, WRAP, 1f));
    return b;
  }

  // ---- a BABAYAGA-looking pop-up: title, text, optional body, a stack of buttons

  private Dialog sheet(String title, String msg, View body, final String[] labels, final Choice cb) {
    final Dialog d = new Dialog(this);
    d.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout p = new LinearLayout(this);
    p.setOrientation(LinearLayout.VERTICAL);
    p.setPadding(dp(20), dp(20), dp(20), dp(16));
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(PANEL);
    g.setCornerRadius(dp(22));
    g.setStroke(dp(2), GREEN);
    p.setBackground(g);

    TextView t = new TextView(this);
    t.setText(title);
    t.setTextColor(GREEN);
    t.setTextSize(20f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    p.addView(t, new LinearLayout.LayoutParams(MATCH, WRAP));
    if (msg != null && msg.length() > 0) {
      TextView m = new TextView(this);
      m.setText(msg);
      m.setTextColor(WHITE);
      m.setTextSize(16f);
      m.setPadding(0, dp(10), 0, 0);
      p.addView(m, new LinearLayout.LayoutParams(MATCH, WRAP));
    }
    if (body != null) {
      LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MATCH, WRAP);
      bp.topMargin = dp(12);
      p.addView(body, bp);
    }
    for (int i = 0; i < labels.length; i++) {
      final int idx = i;
      Button b = makePill(labels[i], 17f, 52, v -> {
        d.dismiss();
        if (cb != null) cb.pick(idx);
      });
      LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MATCH, dp(52));
      bp.topMargin = dp(i == 0 ? 16 : 8);
      p.addView(b, bp);
    }
    d.setContentView(p);
    Window win = d.getWindow();
    if (win != null) win.setBackgroundDrawable(new ColorDrawable(0x00000000));
    d.show();
    if (win != null) {
      win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    return d;
  }

  // ------------------------------------------------------------------ look

  private LinearLayout.LayoutParams fieldParams() {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(60));
    lp.bottomMargin = dp(14);
    return lp;
  }

  /** The green-outline curved box that holds a field. */
  private LinearLayout makePillBox(int radiusDp, int padDp) {
    LinearLayout b = new LinearLayout(this);
    b.setOrientation(LinearLayout.HORIZONTAL);
    b.setGravity(Gravity.CENTER_VERTICAL);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(0x00000000);
    g.setCornerRadius(dp(radiusDp));
    g.setStroke(dp(2), GREEN);
    b.setBackground(g);
    b.setPadding(dp(padDp), 0, dp(padDp), 0);
    return b;
  }

  private EditText makeField(String hint, int inputType) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(GREEN_HINT);
    e.setTextColor(WHITE);
    e.setTextSize(18f);
    e.setInputType(inputType);
    e.setSingleLine(true);
    e.setBackground(null);
    return e;
  }

  /** A green-outline pill with green text and no fill (the same look as the other pages). */
  private Button makePill(String label, float textSp, int minHeightDp, View.OnClickListener l) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(textSp);
    b.setMinHeight(dp(minHeightDp));
    b.setMinWidth(0);
    b.setPadding(dp(6), 0, dp(6), 0);
    b.setOnClickListener(l);
    stylePill(b, false);
    return b;
  }

  /** filled = green with black text (the one that is on); otherwise green outline. */
  private void stylePill(Button b, boolean filled) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(filled ? GREEN : 0x00000000);
    g.setCornerRadius(dp(26));
    g.setStroke(dp(2), GREEN);
    b.setBackground(g);
    b.setTextColor(filled ? BLACK : GREEN);
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  /** The flaming football (assets/babayaga_bg.gif), tinted neon green. No file: plain black. */
  private void loadBackground() {
    try {
      if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.Source src = ImageDecoder.createSource(getAssets(), "babayaga_bg.gif");
        Drawable d = ImageDecoder.decodeDrawable(src);
        d.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
        bgView.setImageDrawable(d);
        if (d instanceof AnimatedImageDrawable) {
          AnimatedImageDrawable ad = (AnimatedImageDrawable) d;
          ad.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
          ad.start();
        }
      } else {
        Bitmap b = loadAssetBitmap("babayaga_bg.gif", 1000);
        if (b != null) {
          bgView.setImageBitmap(b);
          bgView.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
        }
      }
    } catch (Throwable t) {
      // no background picture: plain black
    }
  }

  private Bitmap loadAssetBitmap(String name, int maxWidth) {
    try {
      BitmapFactory.Options o = new BitmapFactory.Options();
      o.inJustDecodeBounds = true;
      InputStream in = getAssets().open(name);
      BitmapFactory.decodeStream(in, null, o);
      in.close();
      int sample = 1;
      while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2;
      BitmapFactory.Options o2 = new BitmapFactory.Options();
      o2.inSampleSize = sample;
      InputStream in2 = getAssets().open(name);
      Bitmap b = BitmapFactory.decodeStream(in2, null, o2);
      in2.close();
      return b;
    } catch (Throwable t) {
      return null;
    }
  }
}
// END OF FILE MainActivity.java (login + Command screen + bridge)
