package com.babayaga.scrapetest;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.InputStream;

/**
 * BABAYAGA, page 1.
 *
 * Opens https://www.sportybet.com/ng/m/ in the app.
 *   Already logged in  -> the SportyBet page just stays there.
 *   Not logged in      -> a BABAYAGA popup asks for the mobile number and password. The app then
 *                         types them into SportyBet's own login box and presses Login behind the
 *                         scenes. The number and password are saved on the phone, so next time the
 *                         popup does not appear unless SportyBet refuses the login.
 *
 * Every selector below comes from the pages saved from SportyBet (logged out, and with the login
 * box open): [data-op=nav-login], [data-op=login-phone], [data-op=login-pswd], [data-op=login-btn],
 * [data-op=login-phone-err], [data-op=login-pswd-err], [data-op=login-popup-close-button].
 *
 * Files: MainActivity.java (this one), AndroidManifest.xml, and in app/src/main/assets:
 * babayaga_wordmark.png and babayaga_bg.gif (the app also runs without them).
 */
public class MainActivity extends Activity {

  private static final String HOME_URL = "https://www.sportybet.com/ng/m/";

  private static final int BLACK = 0xFF000000;
  private static final int GREEN = 0xFF39FF6B;
  private static final int GREEN_HINT = 0x9939FF6B;
  private static final int RED = 0xFFFF5252;

  private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

  // ------------------------------------------------------------------ page scripts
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

  // ------------------------------------------------------------------ state

  private interface Done { void run(String result); }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private SharedPreferences prefs;
  private WebView web;
  private FrameLayout overlay;
  private ImageView bgView;
  private EditText phoneField;
  private EditText passField;
  private TextView errView;
  private TextView closeView;
  private Button loginBtn;
  private LinearLayout busyRow;
  private TextView busyText;

  private boolean dead = false;
  private boolean pollOn = false;
  private boolean loggingIn = false;
  private boolean autoTried = false;
  private boolean dismissed = false;
  private boolean bgLoaded = false;
  private int outCount = 0;
  private int inCount = 0;

  // ------------------------------------------------------------------ life cycle

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (getActionBar() != null) getActionBar().hide();
    if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(BLACK);
    prefs = getSharedPreferences("babayaga", Context.MODE_PRIVATE);

    FrameLayout shell = new FrameLayout(this);
    shell.setBackgroundColor(BLACK);

    web = new WebView(this);
    setupWebView();
    shell.addView(web, new FrameLayout.LayoutParams(MATCH, MATCH));

    buildOverlay();
    shell.addView(overlay, new FrameLayout.LayoutParams(MATCH, MATCH));

    setContentView(shell);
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
      if (!loggingIn) super.onBackPressed();   // on the form: leave the app; while logging in: ignore
      return;
    }
    if (web.canGoBack()) web.goBack();
    else super.onBackPressed();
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
    web.setWebViewClient(new WebViewClient() {
      @Override
      public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        String sc = r.getUrl().getScheme();
        return sc != null && !sc.equals("http") && !sc.equals("https");
      }

      @Override
      public void onPageFinished(WebView v, String url) {
        startPolling();
      }
    });
  }

  // ------------------------------------------------------------------ login state watch

  private void startPolling() {
    if (pollOn || loggingIn || dead) return;
    if (overlay.getVisibility() == View.VISIBLE) return;   // the popup is up: nothing to watch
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
      if (++inCount >= 3) {          // logged in, steady for 3 looks: stay static
        pollOn = false;
        hideOverlay();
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
    loggingIn = false;
    pollOn = false;
    inCount = 3;
    hideOverlay();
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

  // ------------------------------------------------------------------ the BABAYAGA popup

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
    LinearLayout phoneBox = makePillBox();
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
    LinearLayout passBox = makePillBox();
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

    loginBtn = makePill("Login", v -> onLoginTapped());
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

    // close (top right): keeps the SportyBet page without logging in
    closeView = new TextView(this);
    closeView.setText("X");
    closeView.setTextColor(GREEN);
    closeView.setTextSize(24f);
    closeView.setTypeface(Typeface.DEFAULT_BOLD);
    closeView.setGravity(Gravity.CENTER);
    closeView.setOnClickListener(v -> {
      dismissed = true;
      hideOverlay();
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

  // ------------------------------------------------------------------ look

  private LinearLayout.LayoutParams fieldParams() {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(60));
    lp.bottomMargin = dp(14);
    return lp;
  }

  /** The green-outline curved box that holds a field. */
  private LinearLayout makePillBox() {
    LinearLayout b = new LinearLayout(this);
    b.setOrientation(LinearLayout.HORIZONTAL);
    b.setGravity(Gravity.CENTER_VERTICAL);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(0x00000000);
    g.setCornerRadius(dp(30));
    g.setStroke(dp(2), GREEN);
    b.setBackground(g);
    b.setPadding(dp(22), 0, dp(22), 0);
    return b;
  }

  private EditText makeField(String hint, int inputType) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(GREEN_HINT);
    e.setTextColor(0xFFFFFFFF);
    e.setTextSize(18f);
    e.setInputType(inputType);
    e.setSingleLine(true);
    e.setBackground(null);
    return e;
  }

  /** A green-outline pill with green text and no fill (the same look as the other pages). */
  private Button makePill(String label, View.OnClickListener l) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextColor(GREEN);
    b.setTextSize(20f);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(0x00000000);
    g.setCornerRadius(dp(28));
    g.setStroke(dp(2), GREEN);
    b.setBackground(g);
    b.setMinHeight(dp(64));
    b.setOnClickListener(l);
    return b;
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
// END OF FILE MainActivity.java (page 1: SportyBet + login popup)
