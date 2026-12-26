package com.babayaga.scrapetest;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.PixelFormat;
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
import android.net.Uri;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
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
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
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
 * Files: MainActivity.java, Football.java, Markets.java, Basketball.java, Arrangements.java, AndroidManifest.xml and in
 * app/src/main/assets: engine.js, babayaga_wordmark.png, babayaga_bg.gif.
 */
public class MainActivity extends Activity {

  private static final String HOME_URL = "https://www.sportybet.com/ng/m/";
  private static final String SETTING_URL = "https://www.sportybet.com/ng/m/me/setting";
  private static final String FOOTBALL_URL = "https://www.sportybet.com/ng/m/sport/football/today/?source=home&sort=0";
  private static final String VFOOTBALL_URL = "https://www.sportybet.com/ng/m/sport/vFootball/today/?source=home&sort=0";
  private static final String BASKETBALL_URL = "https://www.sportybet.com/ng/m/sport/basketball/today/?source=home&sort=0";

  private static final long SEED = 2026L;          // the simulators give the same answer for the same match data
  private static final int MAX_RANGES = 8;          // how many odds ranges the user can type
  private static final String[] SWS_SPORTS = {"football", "vfootball", "basketball"};
  private static final String[] SWS_LABELS = {"Football", "vFootball", "Basketball"};
  // the walk stops by itself at the pool of every arrangement offered (Arrangements.totals(): 21)

  // phone notifications (only four kinds, and only while the app is not on screen)
  private static final String CHANNEL_EVENTS = "babayaga_events";
  private static final int N_TOTAL = 101, N_BOOKED = 102, N_PLACED = 103, N_ERROR = 104;
  private static final int REQ_NOTIFY = 31;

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
  static final class PickRec {
    final String home, away;
    final double odds;
    final int group;       // the odds range it came from (a number made from the range itself, -1 = unknown)
    PickRec(String h, String a, double o, int g) { home = h; away = a; odds = o; group = g; }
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
  private Button btnFromH, btnFromM, btnToH, btnToM;     // the time frame: clock times picked from a list
  private int fromH, fromM, toH, toM;
  private TextView dayView;                              // "Days +": changes by itself (0 = today, 1 = tomorrow, 2 = ...)
  private boolean frameLocked = false;                   // after Continue: the box shows the grown frame, not the pickers
  private Button btnRange;
  private Button btnSws;
  private Button btnCodes;
  private Button btnFootball;
  private Button btnVFootball;
  private Button btnBasketball;
  private Button btnContinue;
  private Button btnStop;
  private Button btnClear;
  private Button btnSite;
  private Button btnSet;
  private Button btnCustom;
  private final Button[] arrBtns = new Button[Arrangements.ALL.length];
  private String rangesText = "";           // the odds ranges as typed and saved: "1.20-1.40;1.50-1.80"
  private boolean resumeInPlace = false;   // the last walk stopped at an arrangement total: the page is still at the last match
  private boolean lastEndTotal = false;    // the last walk stopped at an arrangement total (Continue keeps the same time frame)
  private FrameLayout codesView;
  private LinearLayout codesCol;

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
  private volatile String walkSport = null;
  private long walkFrom = 0;
  private long walkTo = 0;
  private volatile double[] walkRanges = null;
  private volatile boolean walkNoSim = false;   // SWS: the pick is made at random from the odds in the range, no simulation
  private int restarts = 0;
  private long walkProgressTs = 0;         // kick-off of the last match opened (the walk goes forward in time)
  private int walkDay = 0;                 // which day of the time frame the walk is on (0 = the first)
  private int slipCount = 0;
  private final List<PickRec> picks = new ArrayList<>();
  private final Set<String> handled = new HashSet<>();
  private Runnable afterLoad;              // runs once, after the next page has loaded and the engine is in
  private Runnable stakeNext;
  private Names namesCb;
  private String appliedStake = "";
  private String engineSrc;
  private final List<String> logLines = new ArrayList<>();
  private String rMode = "";                // mode of the R job that is running: bet | book | codes

  // booking finished: the in-app notification (a bar on top) and what it asks
  private TextView bookBanner;
  private int bookedWaiting = 0;

  // background work: a foreground service keeps the app alive, the SportyBet page stays drawn in an invisible overlay,
  // and a small floating circle brings the app back
  private boolean inFront = false;
  private boolean svcOn = false;
  private boolean permAsked = false;
  private WindowManager wm;
  private FrameLayout bgHost;                // holds the SportyBet page while the app is in the background
  private TextView bubble;
  private WindowManager.LayoutParams bubbleLp;
  private boolean bgActive = false;          // the circle is up (and the page is in bgHost when work is running)

  // ------------------------------------------------------------------ life cycle

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (getActionBar() != null) getActionBar().hide();
    if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(BLACK);
    prefs = getSharedPreferences("babayaga", Context.MODE_PRIVATE);
    installCrashCatcher();
    String crash = prefs.getString("crash", "");
    if (crash.length() > 0) {            // the app stopped last time: show why, so it can be fixed
      showCrashScreen(crash);
      return;
    }

    shell = new FrameLayout(this);
    shell.setBackgroundColor(BLACK);
    shell.setKeepScreenOn(true);                 // a walk needs the screen on

    // the SportyBet page: full size, always drawn, always underneath
    web = new WebView(this);
    setupWebView();
    shell.addView(web, new FrameLayout.LayoutParams(MATCH, MATCH));

    buildCommand();
    shell.addView(cmd, new FrameLayout.LayoutParams(MATCH, MATCH));

    buildCodes();
    shell.addView(codesView, new FrameLayout.LayoutParams(MATCH, MATCH));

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

    // the in-app notification: shown once when all bookings are finished; pressing it asks if the user is ready to bet
    bookBanner = new TextView(this);
    bookBanner.setTextColor(BLACK);
    bookBanner.setTextSize(16f);
    bookBanner.setTypeface(Typeface.DEFAULT_BOLD);
    bookBanner.setGravity(Gravity.CENTER);
    bookBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
    GradientDrawable bg = new GradientDrawable();
    bg.setShape(GradientDrawable.RECTANGLE);
    bg.setColor(GREEN);
    bg.setCornerRadius(dp(22));
    bookBanner.setBackground(bg);
    bookBanner.setVisibility(View.GONE);
    bookBanner.setOnClickListener(v -> askReadyToBet());
    FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP);
    blp.topMargin = dp(10);
    blp.leftMargin = dp(12);
    blp.rightMargin = dp(12);
    shell.addView(bookBanner, blp);

    wm = (WindowManager) getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
    setContentView(shell);
    showBusy("Opening SportyBet...");
    web.loadUrl(HOME_URL);
  }

  // ------------------------------------------------------------------ crash report

  /** If the app ever stops, the reason is saved and shown on the next start. */
  private void installCrashCatcher() {
    final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
      try {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        String text = sw.toString();
        if (text.length() > 5000) text = text.substring(0, 5000);
        prefs.edit().putString("crash", text).commit();
      } catch (Throwable x) { /* nothing more can be done */ }
      if (old != null) old.uncaughtException(t, e);
    });
  }

  private void showCrashScreen(String crash) {
    ScrollView sv = new ScrollView(this);
    sv.setBackgroundColor(BLACK);
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setPadding(dp(16), dp(40), dp(16), dp(24));
    col.addView(plain("BABAYAGA stopped last time", 22f, RED, true), new LinearLayout.LayoutParams(MATCH, WRAP));
    TextView hint = plain("Send a screenshot of this to Claude.", 16f, GREEN, false);
    hint.setPadding(0, dp(8), 0, dp(12));
    col.addView(hint, new LinearLayout.LayoutParams(MATCH, WRAP));
    TextView body = plain(crash, 12f, WHITE, false);
    body.setTypeface(Typeface.MONOSPACE);
    col.addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));
    Button go = makePill("Clear this and open the app", 17f, 54, v -> {
      prefs.edit().remove("crash").commit();
      recreate();
    });
    LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(MATCH, dp(54));
    gp.topMargin = dp(20);
    col.addView(go, gp);
    sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));
    setContentView(sv);
  }

  @Override
  protected void onPause() {
    super.onPause();
    try { CookieManager.getInstance().flush(); } catch (Throwable t) { /* ignore */ }
  }

  @Override
  protected void onStart() {
    super.onStart();
    inFront = true;
    comeForeground();
  }

  @Override
  protected void onStop() {
    inFront = false;
    super.onStop();
    if (!isChangingConfigurations()) goBackground();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);       // the floating circle or a phone notification brought the app back: nothing more to do
  }

  @Override
  protected void onDestroy() {
    dead = true;
    ui.removeCallbacksAndMessages(null);
    dropBackground();
    if (isFinishing()) stopKeepAlive();
    if (web != null) {
      web.stopLoading();
      web.destroy();
    }
    super.onDestroy();
  }

  // ------------------------------------------------------------------ background work

  private boolean canOverlay() {
    return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
  }

  private boolean canNotify() {
    return Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
  }

  /** The foreground service keeps the app (and the SportyBet page) alive while other apps are used. */
  private void startKeepAlive() {
    if (svcOn || dead) return;
    try {
      Intent i = new Intent(this, KeepAliveService.class);
      if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
      svcOn = true;
    } catch (Throwable t) {
      status("Background service could not start: " + t);
    }
  }

  private void stopKeepAlive() {
    if (!svcOn) return;
    try { stopService(new Intent(this, KeepAliveService.class)); } catch (Throwable t) { /* ignore */ }
    svcOn = false;
  }

  @SuppressWarnings("deprecation")
  private WindowManager.LayoutParams overlayParams(int w, int h, int flags) {
    return new WindowManager.LayoutParams(w, h,
        Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
        flags, PixelFormat.TRANSLUCENT);
  }

  /**
   * The app left the screen (Home pressed). The floating circle goes up. While work is running the SportyBet page moves
   * into an invisible window over everything (it takes no touches), so the page keeps drawing and the list keeps loading.
   * Without the "display over other apps" permission nothing of this happens.
   */
  private void goBackground() {
    if (dead || !loggedIn || web == null || shell == null || wm == null || !canOverlay()) return;
    showBubble();
    parkOrHoldPage();
  }

  /** Work is running: the page lives in the overlay. Idle: it stays in the (stopped) app, nothing is drawn for nothing. */
  private void parkOrHoldPage() {
    if (!bgActive || dead) return;
    if (busy) {
      if (bgHost != null) return;
      int w = web.getWidth(), h = web.getHeight();
      if (w <= 0 || h <= 0) return;
      try {
        shell.removeView(web);
        bgHost = new FrameLayout(getApplicationContext());
        bgHost.addView(web, new FrameLayout.LayoutParams(w, h));
        WindowManager.LayoutParams lp = overlayParams(w, h,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.alpha = 0.01f;                   // drawn, but nobody sees it
        wm.addView(bgHost, lp);
      } catch (Throwable t) {
        status("Could not keep the page running in the background: " + t);
        restorePage();
      }
    } else {
      restorePage();
    }
  }

  /** The page goes back into the app's own screen (under everything else). */
  private void restorePage() {
    if (bgHost != null) {
      try { wm.removeView(bgHost); } catch (Throwable t) { /* already gone */ }
      try { bgHost.removeView(web); } catch (Throwable t) { /* ignore */ }
      bgHost = null;
    }
    if (web != null && web.getParent() == null && shell != null) {
      shell.addView(web, 0, new FrameLayout.LayoutParams(MATCH, MATCH));
    }
  }

  private void showBubble() {
    if (bgActive) return;
    try {
      bubble = new TextView(getApplicationContext());
      bubble.setText("B");
      bubble.setTextColor(BLACK);
      bubble.setTextSize(20f);
      bubble.setTypeface(Typeface.DEFAULT_BOLD);
      bubble.setGravity(Gravity.CENTER);
      GradientDrawable g = new GradientDrawable();
      g.setShape(GradientDrawable.OVAL);
      g.setColor(GREEN);
      g.setStroke(dp(2), BLACK);
      bubble.setBackground(g);
      int size = dp(50);
      bubbleLp = overlayParams(size, size,
          WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
      bubbleLp.gravity = Gravity.TOP | Gravity.START;
      bubbleLp.x = prefs.getInt("bubbleX", getResources().getDisplayMetrics().widthPixels - size - dp(8));
      bubbleLp.y = prefs.getInt("bubbleY", getResources().getDisplayMetrics().heightPixels / 3);
      bubble.setOnTouchListener(new View.OnTouchListener() {
        private float dx, dy;
        private int startX, startY;
        private boolean moved;
        @Override
        public boolean onTouch(View v, MotionEvent e) {
          switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              dx = e.getRawX(); dy = e.getRawY();
              startX = bubbleLp.x; startY = bubbleLp.y;
              moved = false;
              return true;
            case MotionEvent.ACTION_MOVE:
              if (Math.abs(e.getRawX() - dx) > dp(6) || Math.abs(e.getRawY() - dy) > dp(6)) moved = true;
              if (moved) {
                bubbleLp.x = startX + (int) (e.getRawX() - dx);
                bubbleLp.y = startY + (int) (e.getRawY() - dy);
                try { wm.updateViewLayout(bubble, bubbleLp); } catch (Throwable t) { /* ignore */ }
              }
              return true;
            case MotionEvent.ACTION_UP:
              if (moved) prefs.edit().putInt("bubbleX", bubbleLp.x).putInt("bubbleY", bubbleLp.y).apply();
              else openApp();
              return true;
            default:
              return false;
          }
        }
      });
      wm.addView(bubble, bubbleLp);
      bgActive = true;
    } catch (Throwable t) {
      bubble = null;
      status("Could not show the floating circle: " + t);
    }
  }

  private void openApp() {
    try {
      Intent i = new Intent(this, MainActivity.class);
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      startActivity(i);
    } catch (Throwable t) { /* the circle stays: try again */ }
  }

  /** The app is on screen again: the circle goes, the page comes home. */
  private void comeForeground() {
    dropBackground();
    if (loggedIn) {
      if (bookedWaiting > 0) showBookBanner();
      askPermissionsOnce();
    }
  }

  private void dropBackground() {
    restorePage();
    if (bubble != null) {
      try { wm.removeView(bubble); } catch (Throwable t) { /* already gone */ }
      bubble = null;
    }
    bgActive = false;
  }

  // ---- permissions: notifications and "display over other apps", asked once per start of the app

  private void askPermissionsOnce() {
    if (permAsked || dead || !inFront) return;
    final boolean needOverlay = !canOverlay();
    final boolean needNotify = !canNotify();
    if (!needOverlay && !needNotify) { permAsked = true; return; }
    permAsked = true;
    sheet("Let BABAYAGA work in the background",
        "Allow notifications and 'Display over other apps'. Then the app keeps working while you use other apps, "
            + "shows a small circle when you press Home, and sends a notification when it stops at a total, finishes booking, "
            + "places all bets, or hits an error.",
        null, new String[] {"Allow", "Not now"}, i -> {
          if (i != 0) return;
          if (needNotify && Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
          } else if (needOverlay) {
            openOverlaySettings();
          }
        });
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    if (requestCode == REQ_NOTIFY && !canOverlay()) openOverlaySettings();
  }

  private void openOverlaySettings() {
    try {
      startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
    } catch (Throwable t) {
      status("Open Settings > Apps > BABAYAGA > Display over other apps and allow it.");
    }
  }

  // ---- phone notifications (only while the app is not on screen)

  private void notifyPhone(int id, String title, String text) {
    if (dead || inFront || !canNotify()) return;
    try {
      NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return;
      if (Build.VERSION.SDK_INT >= 26) {
        NotificationChannel ch = new NotificationChannel(CHANNEL_EVENTS, "BABAYAGA events", NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(ch);
      }
      Intent open = new Intent(this, MainActivity.class);
      open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      PendingIntent pi = PendingIntent.getActivity(this, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_EVENTS) : new Notification.Builder(this);
      b.setSmallIcon(R.drawable.babayaga_icon)
          .setContentTitle(title)
          .setContentText(text)
          .setStyle(new Notification.BigTextStyle().bigText(text))
          .setContentIntent(pi)
          .setAutoCancel(true);
      nm.notify(id, b.build());
    } catch (Throwable t) { /* a notification that cannot be shown is not worth stopping for */ }
  }

  // ---- booking finished: the in-app notification, then the question

  private void onBookingFinished() {
    bookedWaiting = Math.max(1, unplacedCount());
    showBookBanner();
    notifyPhone(N_BOOKED, "Booking finished", bookedWaiting + " codes are booked. Open the app to place the bets.");
  }

  private void showBookBanner() {
    if (bookBanner == null) return;
    bookBanner.setText("Booking finished: " + bookedWaiting + " codes booked.\nTap here to place the bets.");
    bookBanner.setVisibility(View.VISIBLE);
  }

  private void hideBookBanner() {
    bookedWaiting = 0;
    if (bookBanner != null) bookBanner.setVisibility(View.GONE);
  }

  private void askReadyToBet() {
    if (busy) {
      status("Work is running. Wait or press Stop first.");
      return;
    }
    final int n = Math.max(unplacedCount(), 0);
    String stake = digits(stakeField);
    sheet("Are you ready to place the bets?",
        n + " booked codes are waiting. Odds that moved or matches that started are on you. "
            + (stake.length() > 0 ? "Stake NGN " + stake + " each." : "The stake on the slip is used."),
        null, new String[] {"Place the bets", "Not now"}, i -> {
          if (i == 0) betAllBooked(false);
          else hideBookBanner();       // the Codes screen still has Bet all booked codes
        });
  }

  @Override
  public void onBackPressed() {
    if (overlay == null) {               // the crash screen is showing
      super.onBackPressed();
      return;
    }
    if (overlay.getVisibility() == View.VISIBLE) {
      if (!loggingIn) super.onBackPressed();   // on the form or the opening screen: leave the app; while logging in: ignore
      return;
    }
    if (codesView.getVisibility() == View.VISIBLE) {       // the Codes screen: back to the Command screen
      codesView.setVisibility(View.GONE);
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
        // the page was reloaded under a running walk: start it again, it skips what it already did.
        // (A page that only changed inside itself still has its walk running: leave that one alone.)
        final String chk = "(function(){try{return BY.running()?'1':'0';}catch(e){return '0';}})()";
        js(chk, r -> {
          if (!"0".equals(r) || !walkActive) return;
          // look again just before starting: the first start of a freshly loaded page may still be on its way
          ui.postDelayed(() -> js(chk, r2 -> {
            if (!"0".equals(r2) || !walkActive) return;
            restarts++;
            runWalk();
          }), 1500);
        });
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

  final class Bridge {
    @JavascriptInterface
    public void log(final String text) {
      ui.post(() -> { if (!dead) status(text); });
    }

    @JavascriptInterface
    public void event(final String json) {
      ui.post(() -> { if (!dead) onEvent(json); });
    }

    /** A match was read. Pick it off the main thread (by simulation, or by odds alone for Scrape with odds), then answer the page. */
    @JavascriptInterface
    public void match(final String id, final String json) {
      final String sport = walkSport;
      final double[] ranges = walkRanges;
      final boolean noSim = walkNoSim;
      Thread t = new Thread(() -> {
        String out;
        try {
          out = noSim ? pickByOdds(json, ranges) : simulate(sport, json, ranges);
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
    boolean ok;
    String reason, market = "", side = "", line = "", home, away;
    double odds = 0, pct = 0;
    int group = -1;
    if ("basketball".equals(sport)) {
      Basketball.Pick p = Basketball.run(m, ranges, SEED);
      ok = p.ok;
      reason = p.reason == null ? "" : p.reason;
      home = p.home;
      away = p.away;
      if (ok) {
        market = p.market; side = p.side; line = p.line; odds = p.odds; pct = p.pct;
        group = ranges == null ? -1 : Football.groupOf(p.odds, ranges);
      }
    } else {
      Football.Pick p = Football.run(m, "vfootball".equals(sport), ranges, SEED);
      ok = p.ok;
      reason = p.reason == null ? "" : p.reason;
      home = p.home;
      away = p.away;
      if (ok) {
        market = p.market; side = p.side; line = p.line; odds = p.odds; pct = p.pct; group = p.group;
      }
    }
    r.put("ok", ok);
    r.put("reason", reason);
    if (ok) {
      r.put("market", market);
      r.put("side", side);
      r.put("line", line);
      r.put("odds", odds);
      r.put("pct", pct);
      r.put("group", group);
    }
    r.put("home", home);
    r.put("away", away);
    return r.toString();
  }

  /**
   * SWS (select without simulation). The odds of the match are scraped as usual, then ONE selection is chosen at random
   * from all the selections whose odds are inside the range (any market; locked selections and selections without odds
   * are left out). The answer has the same shape as simulate(); group is always 0 (an SWS run has one range).
   */
  private static final java.util.Random SWS_RANDOM = new java.util.Random();

  private static String pickByOdds(String matchJson, double[] ranges) throws Exception {
    JSONObject m = new JSONObject(matchJson);
    JSONObject info = m.optJSONObject("match");     // a real match keeps its teams under "match"; a virtual one at the top
    JSONObject src = info != null ? info : m;
    double lo = ranges[0], hi = ranges[1];
    JSONObject r = new JSONObject();
    r.put("home", textOf(src, "homeTeam"));
    r.put("away", textOf(src, "awayTeam"));
    List<JSONObject[]> found = new ArrayList<>();   // {market, selection} for every selection inside the range
    JSONArray markets = m.optJSONArray("markets");
    for (int i = 0; markets != null && i < markets.length(); i++) {
      JSONObject mk = markets.optJSONObject(i);
      JSONArray sels = mk == null ? null : mk.optJSONArray("selections");
      for (int k = 0; sels != null && k < sels.length(); k++) {
        JSONObject s = sels.optJSONObject(k);
        if (s == null || s.optBoolean("locked", false)) continue;
        double odds = s.optDouble("odds", Double.NaN);
        if (textOf(s, "label").isEmpty() || Double.isNaN(odds) || odds < lo || odds > hi) continue;
        found.add(new JSONObject[] {mk, s});
      }
    }
    if (found.isEmpty()) {
      r.put("ok", false);
      r.put("reason", "no odds between " + fmtRange(lo, hi));
      return r.toString();
    }
    JSONObject[] hit = found.get(SWS_RANDOM.nextInt(found.size()));
    String market = textOf(hit[0], "rawMarketName");
    if (market.isEmpty()) market = textOf(hit[0], "marketName");
    r.put("ok", true);
    r.put("reason", "");
    r.put("market", market);
    r.put("side", textOf(hit[1], "label"));
    r.put("line", textOf(hit[1], "line"));
    r.put("odds", hit[1].optDouble("odds", Double.NaN));
    r.put("pct", 0);
    r.put("group", 0);
    return r.toString();
  }

  /** A text value of a JSON object: "" when it is missing or null. */
  private static String textOf(JSONObject o, String key) {
    Object v = o.opt(key);
    return v == null || v == JSONObject.NULL ? "" : String.valueOf(v);
  }

  // ------------------------------------------------------------------ events from the engine

  private void onEvent(String json) {
    try {
      JSONObject e = new JSONObject(json);
      String t = e.optString("t");
      if (t.equals("added")) {
        picks.add(new PickRec(e.optString("home"), e.optString("away"), e.optDouble("odds", 0),
            rangeId(e.optInt("group", -1))));
        slipCount = e.optInt("count", slipCount + 1);
        refreshUi();
      } else if (t.equals("handled")) {
        handled.add(e.optString("id"));
        walkProgressTs = Math.max(walkProgressTs, e.optLong("ts", 0));
        walkDay = e.optInt("day", walkDay);
        restarts = 0;                      // the walk is getting somewhere: a reload now and then is no reason to stop restarting it
      } else if (t.equals("walkDone")) {
        onWalkDone(e);
      } else if (t.equals("stakeDone")) {
        onStakeDone(e);
      } else if (t.equals("slipNames")) {
        onSlipNames(e);
      } else if (t.equals("slipCleared")) {
        picks.clear();
        handled.clear();
        walkProgressTs = 0;
        walkDay = 0;
        slipCount = e.optInt("count", 0);
        busy = false;
        status(slipCount == 0 ? "The slip is empty." : "Slip cleared except " + slipCount + " that would not go.");
        refreshUi();
      } else if (t.equals("code")) {
        storeCode(e.optString("run"), e.optInt("idx", -1), e.optString("kind"), e.optInt("n"), e.optString("code"));
        status("Booked " + e.optString("code") + " (" + e.optInt("n") + " matches)");
      } else if (t.equals("codeDone")) {
        markPlaced(e.optString("run"), e.optInt("idx", -1));
      } else if (t.equals("rDone")) {
        rActive = false;
        busy = false;
        String msg = e.optString("msg", "R finished.");
        status(msg);
        refreshUi();
        if (codesView.getVisibility() == View.VISIBLE) fillCodes();
        if (msg.startsWith("R finished")) {
          if ("book".equals(rMode)) onBookingFinished();                     // booking finished: the bar, once, and a phone notification
          else notifyPhone(N_PLACED, "All bets placed", msg);
        } else if (!msg.startsWith("Stopped")) {
          notifyPhone(N_ERROR, "BABAYAGA stopped with an error", msg);
        }
      } else if (t.equals("rError")) {
        notifyPhone(N_ERROR, "BABAYAGA has an error", e.optString("msg", "The same step keeps failing."));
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
    boolean total = end.startsWith("total ");
    resumeInPlace = total;
    boolean bad = end.startsWith("error") || end.contains("did not load") || end.contains("could not open")
        || end.contains("could not set") || end.contains("outside the days");
    lastEndTotal = total || bad || end.equals("stopped");      // the frame was not used up: Continue keeps it
    if (total) {
      status("Stopped at " + slipCount + " on the slip: an arrangement total. Added " + e.optInt("added")
          + ", skipped " + e.optInt("skipped") + ". Pick an arrangement, or press Continue.");
      refreshUi();
      notifyPhone(N_TOTAL, "Stopped at " + slipCount, "The slip reached " + slipCount + ", an arrangement total. Open the app to pick an arrangement or Continue.");
      return;
    }
    if (bad) notifyPhone(N_ERROR, "BABAYAGA stopped with an error", end);
    status("Finished (" + end + "). Added " + e.optInt("added") + ", skipped " + e.optInt("skipped")
        + ". On the slip: " + slipCount);
    refreshUi();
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

  /** A clock time on a day: dayOffset 0 = today, 1 = tomorrow ... */
  private static long clockAt(int dayOffset, int h, int m) {
    Calendar c = Calendar.getInstance();
    c.add(Calendar.DAY_OF_YEAR, dayOffset);
    c.set(Calendar.HOUR_OF_DAY, h);
    c.set(Calendar.MINUTE, m);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c.getTimeInMillis();
  }

  /** How many days after today a moment falls: 0 = today, 1 = tomorrow, 2 = the day after ... */
  private static int dayIndex(long t) {
    Calendar a = Calendar.getInstance();
    a.set(Calendar.HOUR_OF_DAY, 0); a.set(Calendar.MINUTE, 0); a.set(Calendar.SECOND, 0); a.set(Calendar.MILLISECOND, 0);
    Calendar b = Calendar.getInstance();
    b.setTimeInMillis(t);
    b.set(Calendar.HOUR_OF_DAY, 0); b.set(Calendar.MINUTE, 0); b.set(Calendar.SECOND, 0); b.set(Calendar.MILLISECOND, 0);
    return (int) Math.max(0, Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86400000.0));
  }

  /**
   * From and to as moments, from the clock times picked. From is on today; a To earlier than From is tomorrow (the frame
   * passes midnight). A frame that is already over today moves to tomorrow. Null when From and To are the same time.
   */
  private long[] frame() {
    int f = fromH * 60 + fromM, t = toH * 60 + toM;
    if (f == t) return null;
    int endOff = t < f ? 1 : 0;
    long from = clockAt(0, fromH, fromM), to = clockAt(endOff, toH, toM);
    if (to <= now()) {             // all of it has passed today: the same times tomorrow
      from = clockAt(1, fromH, fromM);
      to = clockAt(endOff + 1, toH, toM);
    }
    return new long[] {from, to};
  }

  private static String two(int v) {
    return v < 10 ? "0" + v : String.valueOf(v);
  }

  private void updateFrameInfo() {
    if (frameInfo == null) return;
    long[] f = frameLocked ? new long[] {walkFrom, walkTo} : frame();
    if (f == null) {
      frameInfo.setText("From and To are the same time");
      frameInfo.setTextColor(RED);
      dayView.setText("0");
      return;
    }
    SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM HH:mm", Locale.US);
    frameInfo.setText(fmt.format(new Date(f[0])) + "  to  " + fmt.format(new Date(f[1])));
    frameInfo.setTextColor(GREEN_DIM);
    dayView.setText(String.valueOf(dayIndex(f[1])));       // changes by itself: 1 once the frame passes today, 2 once it passes tomorrow ...
  }

  private void refreshTimeButtons() {
    btnFromH.setText(two(fromH));
    btnFromM.setText(two(fromM));
    btnToH.setText(two(toH));
    btnToM.setText(two(toM));
    frameLocked = false;
    updateFrameInfo();
  }

  private interface IntPick { void run(int value); }

  /** A list of numbers 00 .. count-1 to pick from (hours or minutes). */
  private void pickNumber(String title, int count, int current, final IntPick cb) {
    final Dialog[] dh = new Dialog[1];
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    LinearLayout row = null;
    for (int v = 0; v < count; v++) {
      if (v % 6 == 0) {
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rp.topMargin = dp(6);
        col.addView(row, rp);
      }
      final int val = v;
      Button b = makePill(two(v), 16f, 46, x -> {
        if (dh[0] != null) dh[0].dismiss();
        cb.run(val);
      });
      stylePill(b, v == current);
      row.addView(b, weightParams(v % 6 == 0 ? 0 : 6));
    }
    for (int v = count; v % 6 != 0; v++) {          // keep the last row's buttons the same width
      View gap = new View(this);
      row.addView(gap, weightParams(6));
    }
    ScrollView sv = new ScrollView(this);
    sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));
    dh[0] = sheet(title, null, sv, new String[] {"Cancel"}, null);
  }

  private void pickHour(final boolean isFrom) {
    if (busy) return;
    pickNumber(isFrom ? "From: hour" : "To: hour", 24, isFrom ? fromH : toH, v -> {
      if (isFrom) fromH = v; else toH = v;
      saveInputs();
      refreshTimeButtons();
    });
  }

  private void pickMinute(final boolean isFrom) {
    if (busy) return;
    pickNumber(isFrom ? "From: minute" : "To: minute", 60, isFrom ? fromM : toM, v -> {
      if (isFrom) fromM = v; else toM = v;
      saveInputs();
      refreshTimeButtons();
    });
  }

  private void loadTimePrefs() {
    Calendar c = Calendar.getInstance();
    int nextHour = (c.get(Calendar.HOUR_OF_DAY) + 1) % 24;
    fromH = prefs.getInt("fromH", nextHour);
    fromM = prefs.getInt("fromM", 0);
    toH = prefs.getInt("toH", (nextHour + 3) % 24);
    toM = prefs.getInt("toM", 0);
  }

  private static String digits(EditText e) {
    return e.getText().toString().replaceAll("[^0-9]", "");
  }

  private void saveInputs() {
    prefs.edit().putString("stake", stakeField.getText().toString())
        .putInt("fromH", fromH).putInt("fromM", fromM).putInt("toH", toH).putInt("toM", toM).apply();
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

  /** Football, vFootball or Basketball button: the walk picks by simulation, inside the odds ranges typed in Odds ranges. */
  private void startSport(String sport) {
    if (busy) return;
    double[] ranges = activeRanges();
    if (ranges == null) {
      status("Choose an odds range first.");
      showRangeList();
      return;
    }
    startWalk(sport, ranges, false);
  }

  /** SWS: the same walk, but each match gets one pick chosen at random from the odds inside the range. No simulation. */
  private void startSws(String sport, double lo, double hi) {
    startWalk(sport, new double[] {lo, hi}, true);
  }

  /** The time frame and the Default Stake, then the walk. ranges = the odds ranges the walk may pick in. */
  private void startWalk(String sport, double[] ranges, boolean noSim) {
    if (busy) return;
    long[] f = frame();
    if (f == null) {
      status("Check the time frame: From and To are the same time.");
      return;
    }
    saveInputs();
    frameLocked = false;
    walkSport = sport;
    resumeInPlace = false;                 // a new run from a button starts from the list
    walkRanges = ranges;
    walkNoSim = noSim;
    lastEndTotal = false;
    walkFrom = f[0];
    walkTo = f[1];
    walkProgressTs = 0;
    walkDay = 0;
    String d = digits(stakeField);
    if (d.length() > 0 && !d.equals(appliedStake)) applyStake(d, this::beginWalk);
    else beginWalk();
  }

  /** Continue: the frame grows by its own width and the walk goes on where it stopped. */
  private void onContinue() {
    if (busy || walkSport == null) return;
    if (!walkNoSim) {                                 // the ranges as they are now; an SWS run keeps its own range
      double[] ranges = activeRanges();
      if (ranges == null) {
        status("Choose an odds range first.");
        showRangeList();
        return;
      }
      walkRanges = ranges;
    }
    if (lastEndTotal) {
      status("Continuing from " + slipCount + " on the slip (same time frame)...");   // the frame was not used up
    } else {
      long width = Math.max(walkTo - walkFrom, 3600000L);
      walkTo += width;
      SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM HH:mm", Locale.US);
      status("Continuing until " + fmt.format(new Date(walkTo)));
    }
    lastEndTotal = false;
    frameLocked = true;          // the Days + box follows the grown frame: it turns to 2 when the frame passes tomorrow
    updateFrameInfo();
    beginWalk();
  }

  private void beginWalk() {
    walkActive = true;
    busy = true;
    restarts = 0;
    refreshUi();
    if (resumeInPlace) {                   // stopped at a total: the page is still at the last match, go on from there
      resumeInPlace = false;
      status("Continuing from the last match...");
      js("(function(){try{return (window.BY&&!BY.running()&&BY.canResume('" + walkSport + "'))?'1':'0';}catch(e){return '0';}})()", r -> {
        if (!walkActive) return;
        if ("1".equals(r)) {
          runWalk(true);
        } else {                           // the page is not where the walk left it: the full start
          status("Opening the " + walkSport + " list...");
          afterLoad = this::runWalk;
          web.loadUrl(listUrl(walkSport));
        }
      });
      return;
    }
    status(walkNoSim
        ? "SWS " + fmtRange(walkRanges[0], walkRanges[1]) + ", no simulation. Opening the " + walkSport + " list..."
        : "Opening the " + walkSport + " list...");
    afterLoad = this::runWalk;
    web.loadUrl(listUrl(walkSport));
  }

  private void runWalk() {
    runWalk(false);
  }

  /** resume = true: go on in place from the last match (Continue after a total stop). */
  private void runWalk(boolean resume) {
    if (!walkActive || dead) return;
    try {
      JSONObject cfg = new JSONObject();
      cfg.put("sport", walkSport);
      cfg.put("from", walkFrom);
      cfg.put("to", walkTo);
      cfg.put("listUrl", listUrl(walkSport));
      cfg.put("oddsOnly", walkNoSim);
      JSONArray h = new JSONArray();
      for (String id : handled) h.put(id);
      cfg.put("handled", h);
      cfg.put("progressTs", walkProgressTs);
      cfg.put("startDay", walkDay);
      cfg.put("resume", resume);
      JSONArray pa = new JSONArray();
      for (int tot : Arrangements.totals()) pa.put(tot);
      cfg.put("pauseAt", pa);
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

  private void onStopTapped() {
    if (!busy) return;
    status("Stopping...");
    js("(function(){try{if(window.BY){BY.stop();BY.rStop();}}catch(e){}return 'ok';})()", r -> { });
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
        new String[] {"Bet arrangement", "Book arrangement", "Full game alone", "Cancel"}, i -> {
          if (i == 2) {
            readNames(names -> {
              try {
                confirmStart(singleState(names, digits(stakeField)),
                    "1 bet with all " + names.size() + " matches together", "bet");
              } catch (Exception e) {
                status("Could not build the bet: " + e);
              }
            });
          } else if (i == 0 || i == 1) {
            final String mode = i == 0 ? "bet" : "book";
            if (m == plan.pool) readNames(names -> followArrangement(plan, names, 1, mode));
            else askVersions(plan, m, mode);
          }
        });
  }

  // ---- custom: the user ticks which sub groups of 9/21/21 or 7/21/21 to play; the last bet (all matches together) follows them

  private void onCustom() {
    if (busy) return;
    if (slipCount < Arrangements.SMALLEST) {
      status("Custom needs at least " + Arrangements.SMALLEST + " matches on the slip.");
      return;
    }
    showCustomPicker();
  }

  private static String joinInts(int[] a) {
    StringBuilder sb = new StringBuilder();
    for (int v : a) { if (sb.length() > 0) sb.append(' '); sb.append(v); }
    return sb.toString();
  }

  private void showCustomPicker() {
    final int n = Arrangements.ALL[0].bets;
    final int[] which = {Math.min(Math.max(prefs.getInt("customPlan", 0), 0), Arrangements.ALL.length - 1)};
    String saved = prefs.getString("customRows", "");
    final CheckBox[] boxes = new CheckBox[n];
    final Button[] planBtns = new Button[Arrangements.ALL.length];
    final Runnable relabel = () -> {
      Arrangements.Plan p = Arrangements.ALL[which[0]];
      for (int i = 0; i < n && i < p.bets; i++) boxes[i].setText("Group " + (i + 1) + "   keeps " + joinInts(p.keepOf(i)));
      for (int i = 0; i < planBtns.length; i++) stylePill(planBtns[i], i == which[0]);
    };

    LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    LinearLayout planRow = new LinearLayout(this);
    planRow.setOrientation(LinearLayout.HORIZONTAL);
    for (int i = 0; i < Arrangements.ALL.length; i++) {
      final int pi = i;
      planBtns[i] = makePill(Arrangements.ALL[i].code, 15f, 46, v -> { which[0] = pi; relabel.run(); });
      planRow.addView(planBtns[i], weightParams(i == 0 ? 0 : 6));
    }
    list.addView(planRow, new LinearLayout.LayoutParams(MATCH, WRAP));
    LinearLayout allRow = new LinearLayout(this);
    allRow.setOrientation(LinearLayout.HORIZONTAL);
    Button allB = makePill("All", 15f, 42, v -> { for (CheckBox c : boxes) c.setChecked(true); });
    Button noneB = makePill("None", 15f, 42, v -> { for (CheckBox c : boxes) c.setChecked(false); });
    allRow.addView(allB, weightParams(0));
    allRow.addView(noneB, weightParams(6));
    LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(MATCH, WRAP);
    arp.topMargin = dp(8);
    list.addView(allRow, arp);
    for (int i = 0; i < n; i++) {
      CheckBox c = new CheckBox(this);
      c.setTextColor(WHITE);
      c.setTextSize(16f);
      c.setChecked(saved.length() > i ? saved.charAt(i) == '1' : false);
      if (Build.VERSION.SDK_INT >= 21) c.setButtonTintList(ColorStateList.valueOf(GREEN));
      c.setPadding(dp(8), dp(8), dp(8), dp(8));
      boxes[i] = c;
      list.addView(c, new LinearLayout.LayoutParams(MATCH, WRAP));
    }
    relabel.run();
    ScrollView sv = new ScrollView(this);
    sv.addView(list, new ViewGroup.LayoutParams(MATCH, WRAP));
    sheet("Custom groups", "Tick the groups to play. The last bet, with all matches together, follows them.", sv,
        new String[] {"OK", "Cancel"}, i -> {
          if (i != 0) return;
          StringBuilder sb = new StringBuilder();
          List<Integer> rows = new ArrayList<>();
          for (int k = 0; k < n; k++) {
            sb.append(boxes[k].isChecked() ? '1' : '0');
            if (boxes[k].isChecked()) rows.add(k);
          }
          prefs.edit().putInt("customPlan", which[0]).putString("customRows", sb.toString()).apply();
          if (rows.isEmpty()) {
            status("Tick at least one group.");
            return;
          }
          int[] pick = new int[rows.size()];
          for (int k = 0; k < pick.length; k++) pick[k] = rows.get(k);
          Arrangements.Plan base = Arrangements.ALL[which[0]];
          onArrangement(Arrangements.subset(base, pick, base.code + " custom " + pick.length));
        });
  }

  private void askVersions(final Arrangements.Plan plan, final int m, final String mode) {
    final EditText n = makeField("How many?", InputType.TYPE_CLASS_NUMBER);
    n.setText("1");
    n.setSelection(1);
    LinearLayout box = makePillBox(16, 16);
    box.addView(n, new LinearLayout.LayoutParams(0, WRAP, 1f));
    sheet(plan.code + ": " + m + " matches",
        "The slip is between totals. Each version drops " + (m - plan.pool)
            + " random matches to reach " + plan.pool + ", taking from every odds range. How many different versions?",
        box, new String[] {"OK", "Cancel"}, i -> {
          if (i != 0) return;
          int v = 1;
          try { v = Integer.parseInt(n.getText().toString().trim()); } catch (Exception e) { v = 1; }
          final int versions = Math.max(1, Math.min(v, 200));
          readNames(names -> followArrangement(plan, names, versions, mode));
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

  /** The R state for "full game alone": every match on the slip in ONE bet. */
  static JSONObject singleState(List<String> names, String stake) throws Exception {
    JSONObject st = baseState(names, stake, "bet", "r" + System.currentTimeMillis());
    JSONArray one = new JSONArray();
    for (int i = 1; i <= names.size(); i++) one.put(i);
    st.put("bets", new JSONArray().put(one));
    st.put("total", 1);
    st.put("single", true);
    st.put("finalAll", false);
    return st;
  }

  static JSONObject baseState(List<String> names, String stake, String mode, String run) throws Exception {
    JSONObject st = new JSONObject();
    st.put("mode", mode);
    st.put("run", run);
    st.put("pool", names.size());
    st.put("names", new JSONArray(names));
    st.put("done", 0);
    st.put("step", 0);
    st.put("code", "");
    st.put("stake", stake);
    st.put("single", false);
    st.put("finalAll", false);
    st.put("fin", 0);
    return st;
  }

  /**
   * The R state for "follow arrangement": the slip is cut down to the arrangement's pool by simulated annealing
   * (one cut per version, taking from every odds range), then each group of the arrangement is one bet.
   * Positions are slip rows, 1 = top. mode "bet": the bets are placed and one last bet with all the matches of the
   * slip follows. mode "book": every bet is only booked (and the full slip too).
   */
  static JSONObject followState(Arrangements.Plan plan, List<String> names, double[] odds, int[] groups, int versions,
                                String stake, long seed, String mode) throws Exception {
    List<int[]> vers = Arrangements.versions(odds, groups, plan.pool, versions, seed);
    List<int[]> bets = Arrangements.bets(plan, vers);
    JSONObject st = baseState(names, stake, mode, "r" + seed);
    JSONArray all = new JSONArray();
    for (int[] b : bets) {
      JSONArray one = new JSONArray();
      for (int p : b) one.put(p);
      all.put(one);
    }
    st.put("bets", all);
    st.put("total", bets.size());
    st.put("versions", vers.size());
    st.put("plan", plan.code);
    st.put("finalAll", "bet".equals(mode));
    return st;
  }

  private void followArrangement(Arrangements.Plan plan, List<String> names, int versions, String mode) {
    int m = names.size();
    if (m < plan.pool) {
      status("The slip shows " + m + " matches. " + plan.code + " needs " + plan.pool + ".");
      return;
    }
    try {
      JSONObject st = followState(plan, names, oddsFor(names, picks), groupsFor(names, picks), versions,
          digits(stakeField), System.currentTimeMillis(), mode);
      int v = st.getInt("versions");
      int total = st.getInt("total");
      String what = total + " bets" + (v > 1 ? " (" + v + " versions x " + plan.bets + ")" : " (" + plan.code + ")")
          + ("bet".equals(mode) ? " + 1 with all " + m + " matches" : " + the code of all " + m + " matches");
      confirmStart(st, what, mode);
    } catch (Exception e) {
      status("Could not build the bets: " + e);
    }
  }

  private void confirmStart(final JSONObject state, String what, final String mode) {
    if (state == null) {
      status("Could not build the bet.");
      return;
    }
    final boolean book = "book".equals(mode);
    String stake = digits(stakeField);
    sheet((book ? "Book " : "Place ") + what + "?",
        book ? "Nothing is placed. Every bet is booked and its code is saved in Codes."
            : (stake.length() > 0 ? "Stake NGN " + stake + " each." : "The stake on the slip is used."),
        null, new String[] {book ? "Book the bets" : "Place the bets", "Cancel"}, i -> {
          if (i == 0) startR(state, book);
        });
  }

  private void startR(JSONObject state, boolean book) {
    busy = true;
    rActive = true;
    rMode = state.optString("mode", book ? "book" : "bet");
    hideBookBanner();
    refreshUi();
    if (book) addRun(state);
    status(book ? "Booking the bets..." : "Placing the bets...");
    js("(function(){try{BY.rStart(" + state.toString() + ");}catch(e){}return 'ok';})()", r -> { });
  }

  /** For each slip row, top to bottom: the index of the pick the app made for that match (-1 = not known). */
  static int[] matchPicks(List<String> names, List<PickRec> picks) {
    int n = names.size();
    int[] idx = new int[n];
    boolean[] used = new boolean[picks.size()];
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
      if (hit >= 0) used[hit] = true;
      idx[i] = hit;
    }
    return idx;
  }

  /** The odds of each slip row, top to bottom, from the picks the app made (unknown rows get the average). */
  static double[] oddsFor(List<String> names, List<PickRec> picks) {
    int[] hit = matchPicks(names, picks);
    int n = names.size();
    double[] o = new double[n];
    double sum = 0;
    int cnt = 0;
    for (int i = 0; i < n; i++) {
      if (hit[i] >= 0) {
        o[i] = picks.get(hit[i]).odds;
        sum += o[i];
        cnt++;
      }
    }
    double mean = cnt > 0 ? sum / cnt : 1.40;
    for (int i = 0; i < n; i++) if (hit[i] < 0) o[i] = mean;
    return o;
  }

  /** The odds range of each slip row (rows the app did not pick all count as one range of their own). */
  static int[] groupsFor(List<String> names, List<PickRec> picks) {
    int[] hit = matchPicks(names, picks);
    int[] g = new int[names.size()];
    for (int i = 0; i < g.length; i++) g[i] = hit[i] >= 0 ? picks.get(hit[i]).group : -1;
    return g;
  }

  // ---- odds selection: the user types the actual ranges (from - to). There are no fixed buckets.

  private static double num(String t) {
    try { return Double.parseDouble(t.trim().replace(',', '.')); } catch (Exception e) { return Double.NaN; }
  }

  private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

  private static String fmt2(double v) { return String.format(Locale.US, "%.2f", v); }

  private static String fmtRange(double lo, double hi) { return fmt2(lo) + "-" + fmt2(hi); }

  /** A from-to range is usable: from at least 1.01, to bigger than from, to at most 100. */
  private static boolean validRange(double lo, double hi) {
    return !Double.isNaN(lo) && !Double.isNaN(hi) && lo >= 1.01 && hi > lo && hi <= 100;
  }

  /** The ranges as typed and saved, "1.20-1.40;1.50-1.80". Only the valid pairs are read. */
  static List<double[]> parseRanges(String text) {
    List<double[]> out = new ArrayList<>();
    for (String part : text.split(";")) {
      String[] ft = part.split("-");
      if (ft.length != 2) continue;
      double lo = num(ft[0]), hi = num(ft[1]);
      if (validRange(lo, hi)) out.add(new double[] {round2(lo), round2(hi)});
    }
    return out;
  }

  /** The chosen ranges as lo, hi, lo, hi ... null = no range chosen. */
  private double[] activeRanges() {
    List<double[]> list = parseRanges(rangesText);
    if (list.isEmpty()) return null;
    double[] out = new double[list.size() * 2];
    for (int i = 0; i < list.size(); i++) {
      out[2 * i] = list.get(i)[0];
      out[2 * i + 1] = list.get(i)[1];
    }
    return out;
  }

  /**
   * A number for a range, made from the range itself (lo x 100 x 100000 + hi x 100), so it stays the same when the
   * ranges are changed later.
   */
  private int rangeId(int group) {
    double[] w = walkRanges;
    if (group < 0 || w == null || group * 2 + 1 >= w.length) return -1;
    return (int) Math.round(w[group * 2] * 100.0) * 100000 + (int) Math.round(w[group * 2 + 1] * 100.0);
  }

  private void loadRangePrefs() {
    if (prefs.contains("ranges")) {
      rangesText = prefs.getString("ranges", "");
      return;
    }
    // first start after the update: the ticks and the Custom range of the old list become typed ranges
    StringBuilder sb = new StringBuilder();
    String p = prefs.getString("rangePick", "");
    for (int i = 0; i < 8; i++) {
      if (i < p.length() && p.charAt(i) == '1') {
        if (sb.length() > 0) sb.append(';');
        sb.append(fmtRange(round2(1.15 + 0.10 * i), round2(1.24 + 0.10 * i)));
      }
    }
    if (prefs.getBoolean("customOn", false)) {
      double lo = num(prefs.getString("customLo", "")), hi = num(prefs.getString("customHi", ""));
      if (validRange(lo, hi)) {
        if (sb.length() > 0) sb.append(';');
        sb.append(fmtRange(round2(lo), round2(hi)));
      }
    }
    rangesText = sb.toString();
  }

  private void saveRangePrefs(String text) {
    rangesText = text;
    prefs.edit().putString("ranges", text).apply();
  }

  private void showRangeList() {
    List<String[]> start = new ArrayList<>();
    for (double[] r : parseRanges(rangesText)) start.add(new String[] {fmt2(r[0]), fmt2(r[1])});
    showRangeEditor(start, null);
  }

  /** The Odds ranges pop-up: a From and a To box for each range. A wrong range brings the pop-up back with the text kept. */
  private void showRangeEditor(List<String[]> rows0, String problem) {
    final LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    final LinearLayout rowsCol = new LinearLayout(this);
    rowsCol.setOrientation(LinearLayout.VERTICAL);
    list.addView(rowsCol, new LinearLayout.LayoutParams(MATCH, WRAP));
    final List<EditText[]> rows = new ArrayList<>();
    if (rows0.isEmpty()) addRangeRow(rowsCol, rows, "", "");
    for (String[] r : rows0) addRangeRow(rowsCol, rows, r[0], r[1]);
    Button add = makePill("Add range", 16f, 46, v -> {
      if (rows.size() < MAX_RANGES) addRangeRow(rowsCol, rows, "", "");
      else status("Up to " + MAX_RANGES + " odds ranges.");
    });
    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(MATCH, WRAP);
    ap.topMargin = dp(10);
    list.addView(add, ap);
    ScrollView sv = new ScrollView(this);
    sv.addView(list, new ViewGroup.LayoutParams(MATCH, WRAP));
    String msg = problem != null ? problem
        : "Type each range yourself, for example 1.35 to 1.44. Each match gets the best pick that falls in any of them.";
    sheet("Odds ranges", msg, sv, new String[] {"OK"}, i -> {
      if (i != 0) return;
      StringBuilder sb = new StringBuilder();
      List<String[]> typed = new ArrayList<>();
      String bad = null;
      for (int k = 0; k < rows.size(); k++) {
        String f = rows.get(k)[0].getText().toString().trim();
        String t = rows.get(k)[1].getText().toString().trim();
        typed.add(new String[] {f, t});
        if (f.isEmpty() && t.isEmpty()) continue;
        double a = num(f), b = num(t);
        if (!validRange(a, b)) {
          if (bad == null) bad = "Range " + (k + 1) + ": From must be at least 1.01, and To bigger than From (up to 100).";
          continue;
        }
        if (sb.length() > 0) sb.append(';');
        sb.append(fmtRange(round2(a), round2(b)));
      }
      if (bad != null) {
        showRangeEditor(typed, bad);
        return;
      }
      saveRangePrefs(sb.toString());
      refreshOddsUi();
    });
  }

  /** One From - To line of a pop-up: two number boxes with a dash between. */
  private LinearLayout rangeRow(EditText lo, EditText hi) {
    lo.setGravity(Gravity.CENTER);
    hi.setGravity(Gravity.CENTER);
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout b1 = makePillBox(20, 8);
    b1.addView(lo, new LinearLayout.LayoutParams(0, WRAP, 1f));
    LinearLayout b2 = makePillBox(20, 8);
    b2.addView(hi, new LinearLayout.LayoutParams(0, WRAP, 1f));
    row.addView(b1, new LinearLayout.LayoutParams(0, dp(46), 1f));
    TextView dash = new TextView(this);
    dash.setText(" - ");
    dash.setTextColor(WHITE);
    dash.setTextSize(20f);
    row.addView(dash, new LinearLayout.LayoutParams(WRAP, WRAP));
    row.addView(b2, new LinearLayout.LayoutParams(0, dp(46), 1f));
    return row;
  }

  private void addRangeRow(LinearLayout col, List<EditText[]> rows, String from, String to) {
    final int decimal = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    EditText lo = makeField("From", decimal);
    EditText hi = makeField("To", decimal);
    lo.setText(from);
    hi.setText(to);
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(MATCH, WRAP);
    rp.topMargin = dp(8);
    col.addView(rangeRow(lo, hi), rp);
    rows.add(new EditText[] {lo, hi});
  }

  // ---- SWS: select without simulation. The user types one odds range and a sport; after scraping, each match gets
  // one pick chosen at random from the odds inside the range.

  private void onSws() {
    if (busy) return;
    String from = prefs.getString("swsFrom", ""), to = prefs.getString("swsTo", "");
    if (from.isEmpty() && to.isEmpty()) {                 // first time: start from the first Odds range, if there is one
      double[] r = activeRanges();
      if (r != null) { from = fmt2(r[0]); to = fmt2(r[1]); }
    }
    showSws(from, to, prefs.getInt("swsSport", 0), null);
  }

  private void showSws(String fromText, String toText, final int sportIdx, String problem) {
    final int[] sel = {sportIdx};
    final int decimal = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    final EditText lo = makeField("From", decimal);
    final EditText hi = makeField("To", decimal);
    lo.setText(fromText);
    hi.setText(toText);
    final Button[] pills = new Button[SWS_LABELS.length];
    LinearLayout sports = new LinearLayout(this);
    sports.setOrientation(LinearLayout.HORIZONTAL);
    for (int k = 0; k < SWS_LABELS.length; k++) {
      final int pick = k;
      pills[k] = makePill(SWS_LABELS[k], 15f, 46, v -> {
        sel[0] = pick;
        for (int j = 0; j < pills.length; j++) stylePill(pills[j], j == sel[0]);
      });
      stylePill(pills[k], k == sel[0]);
      sports.addView(pills[k], weightParams(k == 0 ? 0 : 6));
    }
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    col.addView(rangeRow(lo, hi), new LinearLayout.LayoutParams(MATCH, WRAP));
    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(MATCH, WRAP);
    sp.topMargin = dp(14);
    col.addView(sports, sp);
    String msg = problem != null ? problem
        : "Select without simulation. Type the odds range. After scraping, each match gets one pick chosen at random from the odds inside it.";
    sheet("SWS", msg, col, new String[] {"Start", "Cancel"}, i -> {
      if (i != 0) return;
      String f = lo.getText().toString().trim();
      String t = hi.getText().toString().trim();
      double a = num(f), b = num(t);
      if (!validRange(a, b)) {
        showSws(f, t, sel[0], "From must be at least 1.01, and To bigger than From (up to 100).");
        return;
      }
      prefs.edit().putString("swsFrom", f).putString("swsTo", t).putInt("swsSport", sel[0]).apply();
      startSws(SWS_SPORTS[sel[0]], round2(a), round2(b));
    });
  }

  private void refreshOddsUi() {
    double[] r = activeRanges();
    stylePill(btnRange, r != null);
    if (r == null) {
      rangeInfo.setText("No range chosen");
      return;
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i + 1 < r.length; i += 2) {
      if (sb.length() > 0) sb.append("   ");
      sb.append(String.format(Locale.US, "%.2f-%.2f", r[i], r[i + 1]));
    }
    rangeInfo.setText(sb.toString());
  }

  // ------------------------------------------------------------------ booked codes (kept on the phone)

  // prefs "runs": [ {id, ts, plan, sport, stake, total, items:[{idx, kind "group"|"all", n, code, placed}]} ]
  // idx = the bet's number in the run (0-based); the code of the whole slip is idx -1, kind "all".

  private JSONArray loadRuns() {
    try { return new JSONArray(prefs.getString("runs", "[]")); } catch (Exception e) { return new JSONArray(); }
  }

  private void saveRuns(JSONArray a) {
    prefs.edit().putString("runs", a.toString()).apply();
  }

  private static JSONObject findRun(JSONArray a, String id) {
    for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r != null && id.equals(r.optString("id"))) return r;
    }
    return null;
  }

  private static long runTime(String id) {
    try { return Long.parseLong(id.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; }
  }

  /** A booking run starts: its record is made at once, the codes are added as they come in. */
  private void addRun(JSONObject st) {
    try {
      JSONArray a = loadRuns();
      String id = st.optString("run");
      if (findRun(a, id) != null) return;
      JSONObject r = new JSONObject();
      r.put("id", id);
      r.put("ts", runTime(id));
      r.put("plan", st.optString("plan"));
      r.put("sport", walkSport == null ? "" : walkSport);
      r.put("stake", st.optString("stake"));
      r.put("total", st.optInt("total") + 1);
      r.put("items", new JSONArray());
      a.put(r);
      saveRuns(a);
    } catch (Exception e) { /* the record is made when the first code arrives */ }
  }

  private void storeCode(String run, int idx, String kind, int n, String code) {
    if (run.length() == 0 || code.length() == 0) return;
    try {
      JSONArray a = loadRuns();
      JSONObject r = findRun(a, run);
      if (r == null) {
        r = new JSONObject();
        r.put("id", run);
        r.put("ts", runTime(run));
        r.put("plan", "");
        r.put("sport", walkSport == null ? "" : walkSport);
        r.put("stake", "");
        r.put("total", 0);
        r.put("items", new JSONArray());
        a.put(r);
      }
      JSONArray items = r.getJSONArray("items");
      for (int i = 0; i < items.length(); i++) {
        if (items.getJSONObject(i).optInt("idx", -2) == idx) { saveRuns(a); return; }   // already stored
      }
      JSONObject it = new JSONObject();
      it.put("idx", idx);
      it.put("kind", kind);
      it.put("n", n);
      it.put("code", code);
      it.put("placed", false);
      items.put(it);
      saveRuns(a);
    } catch (Exception e) { /* ignore */ }
  }

  private void markPlaced(String run, int idx) {
    try {
      JSONArray a = loadRuns();
      JSONObject r = findRun(a, run);
      if (r == null) return;
      JSONArray items = r.getJSONArray("items");
      for (int i = 0; i < items.length(); i++) {
        JSONObject it = items.getJSONObject(i);
        if (it.optInt("idx", -2) == idx) it.put("placed", true);
      }
      saveRuns(a);
    } catch (Exception e) { /* ignore */ }
  }

  private void deleteRun(String id) {
    JSONArray a = loadRuns();
    JSONArray out = new JSONArray();
    for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r != null && !id.equals(r.optString("id"))) out.put(r);
    }
    saveRuns(out);
  }

  /** The items of a run in the order they are placed: the bets first, the all-matches code last. */
  private static List<JSONObject> orderedItems(JSONObject run) {
    List<JSONObject> out = new ArrayList<>();
    JSONArray items = run.optJSONArray("items");
    if (items == null) return out;
    for (int i = 0; i < items.length(); i++) {
      JSONObject it = items.optJSONObject(i);
      if (it != null && it.optInt("idx", -1) >= 0) out.add(it);
    }
    java.util.Collections.sort(out, (x, y) -> Integer.compare(x.optInt("idx"), y.optInt("idx")));
    for (int i = 0; i < items.length(); i++) {
      JSONObject it = items.optJSONObject(i);
      if (it != null && it.optInt("idx", -1) < 0) out.add(it);
    }
    return out;
  }

  private int unplacedCount() {
    int c = 0;
    JSONArray a = loadRuns();
    for (int i = 0; i < a.length(); i++) {
      JSONObject r = a.optJSONObject(i);
      if (r == null) continue;
      for (JSONObject it : orderedItems(r)) if (!it.optBoolean("placed")) c++;
    }
    return c;
  }

  private void copyText(String label, String text) {
    try {
      ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
      if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
      Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    } catch (Throwable t) {
      Toast.makeText(this, "Could not copy", Toast.LENGTH_SHORT).show();
    }
  }

  /** The user's one go-ahead: every booked code that is not placed yet is loaded and bet. ask = false when the user already said yes. */
  private void betAllBooked(final boolean ask) {
    if (busy) return;
    try {
      JSONArray a = loadRuns();
      List<JSONObject> runs = new ArrayList<>();
      for (int i = 0; i < a.length(); i++) { JSONObject r = a.optJSONObject(i); if (r != null) runs.add(r); }
      java.util.Collections.sort(runs, (x, y) -> Long.compare(x.optLong("ts", 0L), y.optLong("ts", 0L)));
      JSONArray items = new JSONArray();
      int groups = 0, alls = 0;
      for (JSONObject r : runs) {
        for (JSONObject it : orderedItems(r)) {
          if (it.optBoolean("placed")) continue;
          JSONObject o = new JSONObject();
          o.put("code", it.optString("code"));
          o.put("n", it.optInt("n"));
          o.put("kind", it.optString("kind"));
          o.put("run", r.optString("id"));
          o.put("idx", it.optInt("idx"));
          items.put(o);
          if ("all".equals(it.optString("kind"))) alls++; else groups++;
        }
      }
      if (items.length() == 0) {
        status("No booked codes to bet.");
        return;
      }
      final JSONObject st = new JSONObject();
      st.put("mode", "codes");
      st.put("items", items);
      st.put("total", items.length());
      st.put("done", 0);
      st.put("step", 0);
      st.put("rebet", false);
      st.put("pool", 0);
      st.put("code", "");
      st.put("stake", digits(stakeField));
      st.put("single", false);
      if (!ask) {                         // the user already answered "ready" on the booking notification
        codesView.setVisibility(View.GONE);
        startR(st, false);
        return;
      }
      String stake = digits(stakeField);
      sheet("Bet " + items.length() + " booked codes?",
          groups + " group bets (a full-game bet and a Flexi bet each) and " + alls
              + " all-matches bets. Odds that moved or matches that started are on you. "
              + (stake.length() > 0 ? "Stake NGN " + stake + " each." : "The stake on the slip is used."),
          null, new String[] {"Bet them all", "Cancel"}, i -> {
            if (i != 0) return;
            codesView.setVisibility(View.GONE);
            startR(st, false);
          });
    } catch (Exception e) {
      status("Could not start: " + e);
    }
  }

  // ------------------------------------------------------------------ the Codes screen

  private void buildCodes() {
    codesView = new FrameLayout(this);
    codesView.setBackgroundColor(BLACK);
    codesView.setClickable(true);                // the Command screen underneath gets no touches
    codesView.setVisibility(View.GONE);
    ScrollView sv = new ScrollView(this);
    sv.setFillViewport(true);
    codesCol = new LinearLayout(this);
    codesCol.setOrientation(LinearLayout.VERTICAL);
    codesCol.setPadding(dp(16), dp(18), dp(16), dp(24));
    sv.addView(codesCol, new ViewGroup.LayoutParams(MATCH, WRAP));
    codesView.addView(sv, new FrameLayout.LayoutParams(MATCH, MATCH));
  }

  private void showCodes() {
    hideKb();
    fillCodes();
    codesView.setVisibility(View.VISIBLE);
  }

  private TextView plain(String text, float sp, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(color);
    t.setTextSize(sp);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    return t;
  }

  private void fillCodes() {
    codesCol.removeAllViews();
    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    head.addView(plain("Codes", 24f, GREEN, true), new LinearLayout.LayoutParams(0, WRAP, 1f));
    Button close = makePill("Close", 16f, 44, v -> codesView.setVisibility(View.GONE));
    head.addView(close, new LinearLayout.LayoutParams(dp(96), dp(44)));
    codesCol.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

    final int open = unplacedCount();
    Button all = makePill("Bet all booked codes (" + open + ")", 17f, 54, v -> betAllBooked(true));
    look(all, !busy && open > 0);
    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(MATCH, dp(54));
    ap.topMargin = dp(16);
    codesCol.addView(all, ap);

    JSONArray a = loadRuns();
    List<JSONObject> runs = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) { JSONObject r = a.optJSONObject(i); if (r != null) runs.add(r); }
    java.util.Collections.sort(runs, (x, y) -> Long.compare(y.optLong("ts", 0L), x.optLong("ts", 0L)));
    if (runs.isEmpty()) {
      TextView none = plain("No booked codes yet. Choose Book arrangement on the Command screen.", 16f, GREEN_DIM, false);
      none.setPadding(dp(2), dp(22), dp(2), 0);
      codesCol.addView(none, new LinearLayout.LayoutParams(MATCH, WRAP));
      return;
    }
    SimpleDateFormat fmt = new SimpleDateFormat("EEE d MMM HH:mm", Locale.US);
    for (final JSONObject r : runs) {
      final List<JSONObject> items = orderedItems(r);
      int placed = 0;
      for (JSONObject it : items) if (it.optBoolean("placed")) placed++;
      TextView title = plain(fmt.format(new Date(r.optLong("ts", 0L))) + "   " + r.optString("plan")
          + (r.optString("sport").length() > 0 ? "   " + r.optString("sport") : ""), 17f, GREEN, true);
      title.setPadding(dp(2), dp(24), dp(2), 0);
      codesCol.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
      TextView sub = plain(items.size() + " codes, " + placed + " placed"
          + (r.optString("stake").length() > 0 ? ", stake " + r.optString("stake") : ""), 14f, GREEN_DIM, false);
      sub.setPadding(dp(2), dp(2), dp(2), dp(6));
      codesCol.addView(sub, new LinearLayout.LayoutParams(MATCH, WRAP));
      LinearLayout tools = new LinearLayout(this);
      tools.setOrientation(LinearLayout.HORIZONTAL);
      Button copy = makePill("Copy all", 15f, 42, v -> {
        StringBuilder sb = new StringBuilder();
        for (JSONObject it : items) {
          if (sb.length() > 0) sb.append('\n');
          sb.append("all".equals(it.optString("kind")) ? "All" : "Bet " + (it.optInt("idx") + 1))
              .append(' ').append(it.optString("code"));
        }
        copyText("Booking codes", sb.toString());
      });
      Button del = makePill("Delete", 15f, 42, v -> sheet("Delete these " + items.size() + " codes?",
          "They are only removed from this phone.", null, new String[] {"Delete", "Cancel"}, i -> {
            if (i == 0) { deleteRun(r.optString("id")); fillCodes(); }
          }));
      tools.addView(copy, weightParams(0));
      tools.addView(del, weightParams(8));
      codesCol.addView(tools, new LinearLayout.LayoutParams(MATCH, WRAP));
      for (final JSONObject it : items) {
        boolean isAll = "all".equals(it.optString("kind"));
        String label = (it.optBoolean("placed") ? "\u2713 " : "") + (isAll ? "All matches" : "Bet " + (it.optInt("idx") + 1))
            + "   " + it.optInt("n") + " matches   " + it.optString("code");
        TextView line = plain(label, 16f, it.optBoolean("placed") ? GREEN_DIM : WHITE, false);
        line.setPadding(dp(2), dp(9), dp(2), dp(9));
        line.setOnClickListener(v -> copyText("Booking code", it.optString("code")));
        codesCol.addView(line, new LinearLayout.LayoutParams(MATCH, WRAP));
      }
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
            if (c == 0 && !busy) { picks.clear(); handled.clear(); walkProgressTs = 0; walkDay = 0; }
            refreshUi();
          }
          if (!busy) updateFrameInfo();          // the Days + box follows the clock (midnight passes, a frame that is over moves to tomorrow)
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
    look(btnSws, idle);
    look(btnClear, idle && slipCount > 0);
    look(btnSet, idle);
    for (int i = 0; i < arrBtns.length; i++) {
      look(arrBtns[i], idle && Arrangements.complete(Arrangements.ALL[i], slipCount));
    }
    look(btnCustom, idle && slipCount >= Arrangements.SMALLEST);
    for (Button b : new Button[] {btnFromH, btnFromM, btnToH, btnToM}) look(b, idle);
    btnStop.setVisibility(busy ? View.VISIBLE : View.GONE);
    countView.setText(String.valueOf(slipCount));
    if (bgActive) parkOrHoldPage();            // in the background: the page lives in the overlay only while work is running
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
    startKeepAlive();                 // from here on the app can keep working while other apps are used
    askPermissionsOnce();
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
    if (floatB != null) floatB.setVisibility(View.GONE);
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
    col.addView(sectionLabel("Time frame (clock time)"));
    loadTimePrefs();
    LinearLayout frameRow = new LinearLayout(this);
    frameRow.setOrientation(LinearLayout.HORIZONTAL);
    frameRow.setGravity(Gravity.CENTER_VERTICAL);
    btnFromH = makePill("00", 18f, 46, v -> pickHour(true));
    btnFromM = makePill("00", 18f, 46, v -> pickMinute(true));
    btnToH = makePill("00", 18f, 46, v -> pickHour(false));
    btnToM = makePill("00", 18f, 46, v -> pickMinute(false));
    frameRow.addView(smallLabel("From"));
    frameRow.addView(btnFromH, pickParams());
    frameRow.addView(colon());
    frameRow.addView(btnFromM, pickParams());
    View sep = new View(this);
    frameRow.addView(sep, new LinearLayout.LayoutParams(dp(14), dp(1)));
    frameRow.addView(smallLabel("To"));
    frameRow.addView(btnToH, pickParams());
    frameRow.addView(colon());
    frameRow.addView(btnToM, pickParams());
    col.addView(frameRow, new LinearLayout.LayoutParams(MATCH, WRAP));
    // "Days +": no typing, it changes by itself (0 today, 1 once the frame passes today, 2 once it passes tomorrow ...)
    LinearLayout dayRow = new LinearLayout(this);
    dayRow.setOrientation(LinearLayout.HORIZONTAL);
    dayRow.setGravity(Gravity.CENTER_VERTICAL);
    dayView = new TextView(this);
    dayView.setText("0");
    dayView.setTextColor(WHITE);
    dayView.setTextSize(18f);
    dayView.setTypeface(Typeface.DEFAULT_BOLD);
    dayView.setGravity(Gravity.CENTER);
    LinearLayout dayBox = makePillBox(23, 8);
    dayBox.addView(dayView, new LinearLayout.LayoutParams(0, WRAP, 1f));
    LinearLayout.LayoutParams dbp = new LinearLayout.LayoutParams(dp(52), dp(46));
    dbp.rightMargin = dp(8);
    dayRow.addView(smallLabel("Days +"));
    dayRow.addView(dayBox, dbp);
    frameInfo = new TextView(this);
    frameInfo.setTextColor(GREEN_DIM);
    frameInfo.setTextSize(14f);
    frameInfo.setPadding(dp(4), 0, 0, 0);
    dayRow.addView(frameInfo, new LinearLayout.LayoutParams(0, WRAP, 1f));
    LinearLayout.LayoutParams drp = new LinearLayout.LayoutParams(MATCH, WRAP);
    drp.topMargin = dp(8);
    col.addView(dayRow, drp);
    refreshTimeButtons();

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
    btnRange = makePill("Odds ranges", 16f, 50, v -> showRangeList());
    odds.addView(btnRange, weightParams(0));
    btnSws = makePill("SWS", 16f, 50, v -> onSws());
    odds.addView(btnSws, weightParams(6));
    col.addView(odds, new LinearLayout.LayoutParams(MATCH, WRAP));
    rangeInfo = new TextView(this);
    rangeInfo.setTextColor(GREEN_DIM);
    rangeInfo.setTextSize(14f);
    rangeInfo.setPadding(dp(4), dp(6), 0, 0);
    col.addView(rangeInfo, new LinearLayout.LayoutParams(MATCH, WRAP));
    loadRangePrefs();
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
    btnStop = makePill("Stop", 16f, 50, v -> onStopTapped());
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
    for (int i = 0; i < Arrangements.ALL.length; i++) {
      final Arrangements.Plan plan = Arrangements.ALL[i];
      Button b = makePill(plan.code, 15f, 50, v -> onArrangement(plan));
      arrBtns[i] = b;
      arr1.addView(b, weightParams(i == 0 ? 0 : 6));
    }
    btnCustom = makePill("Custom", 15f, 50, v -> onCustom());
    arr1.addView(btnCustom, weightParams(6));
    col.addView(arr1, new LinearLayout.LayoutParams(MATCH, WRAP));

    // clear / site
    LinearLayout tools = new LinearLayout(this);
    tools.setOrientation(LinearLayout.HORIZONTAL);
    btnClear = makePill("Clear slip", 15f, 46, v -> {
      if (busy) return;
      sheet("Drop all " + slipCount + " matches?", null, null, new String[] {"Drop all", "Cancel"}, i -> {
        if (i == 0) clearAll();
      });
    });
    btnCodes = makePill("Codes", 15f, 46, v -> showCodes());
    btnSite = makePill("SportyBet", 15f, 46, v -> showSite());
    tools.addView(btnClear, weightParams(0));
    tools.addView(btnCodes, weightParams(8));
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

  private LinearLayout.LayoutParams pickParams() {
    return new LinearLayout.LayoutParams(dp(52), dp(46));
  }

  private TextView colon() {
    TextView t = new TextView(this);
    t.setText(":");
    t.setTextColor(WHITE);
    t.setTextSize(20f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setPadding(dp(4), 0, dp(4), dp(2));
    return t;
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
      LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MATCH, body instanceof ScrollView ? dp(330) : WRAP);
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
