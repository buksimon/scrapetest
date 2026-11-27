package com.babayaga.scrapetest;

import android.app.Activity;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BABAYAGA Flashscore half-data walker, app v3.1: two pages in one app (v3.1 adds the LEAGUE TABLE).
 *
 *  Page 1  Paste ONE Flashscore match link, or choose the SportyBet file (the list of matches).
 *          Either one is enough to go to Page 2. A pasted link wins over a file that was loaded.
 *  Page 2  The walker. Login = type your own Flashscore login in the page, the app keeps it.
 *          With a link from Page 1 the button says Scrap and walks that one match. With no link
 *          (a SportyBet file loaded) it says Scrap all and walks the matches of your Flashscore
 *          favorites. Open, Download, Clear, Login and Load file are as before; Load file only
 *          counts the matches in a saved Flashscore file.
 *  The BABAYAGA wordmark at the top is the home key. Football only.
 *
 * Files: FlashscoreActivity.java (this one) and Core.java (it reads the SportyBet file for Page 1) in the
 * same folder, and in app/src/main/assets: babayaga_wordmark.png and babayaga_bg.gif (the app also
 * runs without them).
 *
 * WHAT IS COLLECTED: HALF DATA ONLY.
 *  - The main match: its SUMMARY (teams, competition, round, date, kickoff) and its LEAGUE TABLE:
 *    the STANDINGS tab with its Overall, Home and Away views, every team of the table as a row
 *    (rank, team, MP, W, D, L, goals for and against, GD, points, last-5 form, next match, and
 *    match_team = true for the two teams of this match). In the file it is
 *    main_match.tabs.standings.{overall, home, away}; each view has tables[].rows[] and a
 *    readable "text" copy. Form is written newest first. A competition with no STANDINGS tab
 *    is "missing" (not a failure).
 *  - The 2 latest head-to-head matches and the 10 latest LEAGUE matches of each team (the league is
 *    the competition code most of its latest matches carry, so friendlies, cups and European games
 *    are left out). Each of them gets:
 *      SUMMARY  the match header, the 1st half and 2nd half scores and every goal with its minute
 *               and the running score. Referee, venue, TV, preview and the stats block are dropped.
 *      STATS    the 1ST HALF and the 2ND HALF views only (the MATCH view is opened but not kept).
 *  - Not collected any more: full-match stats, lineups, player stats, commentary, report.
 *
 * FAVORITES MODE. With no link, Open loads https://www.flashscore.com/favorites/ (big and bright, so
 * you can log in to Flashscore inside the app: the login stays) and says how many football matches
 * it found there. Scrap all then walks every one of those matches, one after the other, with
 * exactly the walk below, and saves ONE file: flashscore_favorites_<time>.json =
 * { exportedAt, source, totalMatches, matches: [ one object per match ] }.
 * Stop saves the matches finished so far (and the one in progress). A pasted match link walks one
 * match and saves one file: flashscore_<mid>_<time>.json.
 *
 * The walk of one match, from its Flashscore match link with ?mid=:
 *  1. Main match: answer the consent box and the age check, wait until the page is really loaded
 *     (the tab row is on screen), then save its SUMMARY. Then the STANDINGS tab is opened and its
 *     Overall, Home and Away tables are read (each one only after its rows are on screen and have
 *     stopped changing, and after the table has really changed from the view before it).
 *  2. H2H tab: "Show more matches" is clicked every time (and again while a team has fewer than
 *     10 league matches). Then the 10 latest LEAGUE matches of each team and the 2 latest
 *     head-to-head matches are taken. The main match is never taken from those lists. A match in
 *     more than one list is opened once.
 *  3. Each of those matches gets its SUMMARY and its STATS (1st half, 2nd half).
 *  4. A page that does not load is loaded again. After a tab is clicked its data must really be
 *     on screen before it is read; a click that did not open the tab is repeated.
 *  5. After one round, the app goes back to each played match that has an empty tab, or a half tab
 *     it did not find, and reads only what is still missing (up to 2 extra rounds; stops early
 *     when nothing new comes).
 *  6. A tab not in the tab row is "missing". A tab that came back blank is "empty". A tab where
 *     the page says there is no data is listed as empty but is not a failure. A match is
 *     complete when no tab came back blank and its summary was captured (a match not played
 *     yet: when its summary was captured).
 *
 * For the notification on Android 13+, AndroidManifest.xml needs
 *   <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
 */
public class FlashscoreActivity extends Activity {

  // ---------------------------------------------------------------- theme

  private static final int BLACK = 0xFF000000;
  private static final int GREEN = 0xFF39FF6B;
  private static final int GREEN_HINT = 0x9939FF6B;
  private static final int GREEN_DIM = 0x3339FF6B;
  private static final int RED = 0xFFFF3B3B;
  private static final int WHITE = 0xFFFFFFFF;

  /** Matches to walk: the latest league matches of each team and the head-to-head matches. */
  private static final int H2H_COUNT = 2;
  private static final int LAST_COUNT = 10;
  private static final int TARGET_TOTAL = H2H_COUNT + 2 * LAST_COUNT;

  /** The views of the league table (STANDINGS tab), in the order they are read. */
  private static final String[] STAND_VIEWS = {"overall", "home", "away"};

  /** How many of a team's latest matches are looked at to find its league. */
  private static final int LEAGUE_WINDOW = 12;
  /** Most "Show more matches" rounds, and most extra passes over pages with empty tabs. */
  private static final int MAX_MORE_ROUNDS = 8;
  private static final int MAX_RETRY_PASSES = 2;

  /** A list row starts with the date, then the competition code: "27.09.26 L2 Alianza ...". */
  private static final Pattern ROW_CODE = Pattern.compile("^\\d{2}\\.\\d{2}\\.\\d{2}\\s+(\\S+)\\s");

  /** Competition codes that are never a team's league. Only used to break a tie. */
  private static final Set<String> NOT_LEAGUE = new HashSet<>(java.util.Arrays.asList(
      "FRI", "FRIENDLY", "CUP", "UCL", "UEL", "UECL", "ECL", "CL", "EL"));

  /** The page whose matches are walked when there is no link (Scrap all). */
  private static final String FAV_URL = "https://www.flashscore.com/favorites/";

  private static final String CHANNEL_ID = "scrap_done";
  private static final int NOTIF_ID = 7;
  private static final int REQ_NOTIF = 11;

  /** The tab row at the top of a match page. Everything before it is the match header. */
  private static final String[] NAV_LABELS = {
      "MATCH", "REPORT", "ODDS", "H2H", "STANDINGS", "NEWS", "VIDEO",
      "SUMMARY", "STATS", "LINEUPS", "PLAYER STATS", "COMMENTARY"};

  /** Labels that belong to the odds block. The block is dropped. */
  private static final String[] ODDS_LABELS = {
      "ODDS", "1X2", "OVER/UNDER", "BOTH TEAMS TO SCORE", "DOUBLE CHANCE",
      "PLACE A BET", "BONUS OFFERS"};

  /** Single lines that are never data: ads, video, "show more" buttons. */
  private static final String[] NOISE_LINES = {
      "SKIP TO MAIN CONTENT", "ADVERTISEMENT", "AD", "SHOW MORE", "SHOW LESS",
      "SHOW FULL PREVIEW", "SHOW MORE MATCHES", "SHOW ALL STANDINGS", "VIDEO PREVIEW",
      "MATCH HIGHLIGHTS", "YOUTUBE", "1XBET"};

  /** Sub-tab and column labels. A tab that has only these (or "no data" lines) is empty. */
  private static final String[] SUB_LABELS = {
      "MATCH", "1ST HALF", "2ND HALF", "TOP STATS", "SHOTS", "ATTACK", "PASSES", "DEFENSE",
      "GOALKEEPING", "GENERAL", "ALL", "AVG. RATING", "MARKET VALUE", "AGE", "HEIGHT", "OVERALL"};

  private static final Pattern NO_DATA = Pattern.compile(
      "(?i)\\bno\\b.{0,40}\\b(data|statistics|stats|information|commentary|lineups?|events?|report|available)\\b"
     + "|not available|unavailable");

  // ---------------------------------------------------------------- page scripts

  /** Everything visible on the page, as text. */
  private static final String SNAP_JS =
      "(function(){return document.body?document.body.innerText:'';})()";

  /**
   * Page state for the "Page ready" check: a hash of the visible text (so we can see when it
   * stops changing), whether the match tab row is really on screen (two or more tabs: the page
   * has loaded, not just its text skeleton), and whether the age check is up.
   */
  private static final String READY_JS =
      "(function(){try{"
     + "var s=document.body?document.body.innerText:'';"
     + "var h=0;for(var i=0;i<s.length;i++){h=((h<<5)-h+s.charCodeAt(i))|0;}"
     + "var u=s.toUpperCase();"
     + "var tc=0;var tt=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var k=0;k<tt.length;k++){if(tt[k].offsetParent!==null)tc++;}"
     + "return JSON.stringify({h:h,n:s.length,tabs:(tc>=2),tc:tc,age:(u.indexOf('LEGAL AGE')>=0)});"
     + "}catch(err){return JSON.stringify({h:0,n:0,tabs:false,tc:0,age:false});}})()";

  /**
   * Answers a cookie / consent box if one is on screen. "Do not consent" style buttons are
   * tried first; only if the box has none, the "Consent / Accept" button. Returns "rejected",
   * "accepted" or "none".
   */
  private static final String CONSENT_JS =
      "(function(){try{"
     + "function vis(e){return e&&e.offsetParent!==null;}"
     + "function norm(e){return (e.innerText||e.value||'').replace(/\\s+/g,' ').trim().toLowerCase();}"
     + "var rej=['#onetrust-reject-all-handler','.fc-cta-do-not-consent','#didomi-notice-disagree-button'];"
     + "var acc=['#onetrust-accept-btn-handler','.fc-cta-consent','#didomi-notice-agree-button'];"
     + "var rejRe=/^(do not consent|reject all|reject|refuse all|refuse|disagree|decline|deny all|deny)$/;"
     + "var accRe=/^(consent|i accept|accept all|accept|agree|agree and close|allow all|got it)$/;"
     + "var btn=document.querySelectorAll('button,a,[role=button],input[type=button]');"
     + "var i,e;"
     + "for(i=0;i<rej.length;i++){e=document.querySelector(rej[i]);if(vis(e)){e.click();return 'rejected';}}"
     + "for(i=0;i<btn.length;i++){if(vis(btn[i])&&rejRe.test(norm(btn[i]))){btn[i].click();return 'rejected';}}"
     + "for(i=0;i<acc.length;i++){e=document.querySelector(acc[i]);if(vis(e)){e.click();return 'accepted';}}"
     + "var box=document.body?document.body.innerText.toLowerCase():'';"
     + "if(box.indexOf('we and our partners')>=0||box.indexOf('your privacy choices')>=0||box.indexOf('we value your privacy')>=0){"
     + "for(i=0;i<btn.length;i++){if(vis(btn[i])&&accRe.test(norm(btn[i]))){btn[i].click();return 'accepted';}}}"
     + "return 'none';"
     + "}catch(err){return 'none';}})()";

  /**
   * Finds the H2H tab's sections: HEAD-TO-HEAD MATCHES and LAST MATCHES: <team> (page order,
   * home team first). The page writes the headings in normal case and shows them in capitals, so
   * they are compared in capitals, case-blind. Rows are the links inside a section that carry a
   * dd.mm.yy date; the row text is read as shown ("25.10.26 L2 Home Away 1 0 W"). If the page has
   * no section blocks, the headings are found by walking the page text instead.
   */
  private static final String H2H_LIST_JS =
      "(function(){try{"
     + "function norm(s){return (s||'').replace(/\\s+/g,' ').trim();}"
     + "function kind(u){if(u.indexOf('HEAD-TO-HEAD')===0)return 'h2h';if(u.indexOf('LAST MATCHES')===0)return 'last';return '';}"
     + "function nm(raw){return norm(raw).replace(/^last matches:?\\s*/i,'').toUpperCase();}"
     + "function rowsOf(root){var o=[];var seen={};var a=root.querySelectorAll('a[href]');"
     + "for(var k=0;k<a.length;k++){var it=norm(a[k].innerText||a[k].textContent);"
     + "if(!dateRe.test(it))continue;var h=a[k].href||'';if(h&&seen[h+it])continue;seen[h+it]=1;"
     + "o.push({h:h,t:it.slice(0,160)});}return o;}"
     + "var dateRe=/\\d{2}\\.\\d{2}\\.\\d{2}/;"
     + "var sections=[];"
     + "var secs=document.querySelectorAll('.h2h__section');"
     + "for(var i=0;i<secs.length;i++){var s=secs[i];"
     + "var hd=s.querySelector('[data-testid=\"wcl-overline-02\"]')||s.querySelector('[data-testid^=\"wcl-headerSection\"]');"
     + "var raw=hd?(hd.innerText||hd.textContent||''):'';"
     + "var ty=kind(norm(raw).toUpperCase());if(!ty)continue;"
     + "sections.push({type:ty,name:(ty==='h2h'?'HEAD-TO-HEAD':nm(raw)),rows:rowsOf(s),dates:0});}"
     + "if(sections.length===0){"
     + "var cur=null;var lastHeading='';var all=document.querySelectorAll('*');"
     + "for(var j=0;j<all.length;j++){var e=all[j];"
     + "var tc=e.textContent||'';"
     + "if(tc.length>0&&tc.length<80){var t=norm(e.innerText||tc).toUpperCase();"
     + "if(t.length>0&&t.length<80&&kind(t)){"
     + "if(t===lastHeading)continue;lastHeading=t;"
     + "cur={type:kind(t),name:(kind(t)==='h2h'?'HEAD-TO-HEAD':nm(e.innerText||tc)),rows:[],dates:0};sections.push(cur);continue;}}"
     + "if(!cur)continue;"
     + "if(e.tagName==='A'){var it=norm(e.innerText||e.textContent);"
     + "if(dateRe.test(it)){var hh=e.href||'';var dup=false;"
     + "for(var q=0;q<cur.rows.length;q++){if(cur.rows[q].h===hh&&cur.rows[q].t===it.slice(0,160)){dup=true;break;}}"
     + "if(!dup)cur.rows.push({h:hh,t:it.slice(0,160)});}}}}"
     + "return JSON.stringify({sections:sections});"
     + "}catch(err){return JSON.stringify({sections:[],err:String(err)});}})()";

  /**
   * The date of the main match as the lists show it: "23.10.2026 13:30" in the match header
   * becomes "23.10.26" (the page title's 23/10/2026 is the fallback). Empty if not found.
   */
  private static final String PAGE_DATE_JS =
      "(function(){try{"
     + "var e=document.querySelector('.duelParticipant__startTime');"
     + "var t=e?(e.innerText||e.textContent||''):'';"
     + "var m=/(\\d{2})\\.(\\d{2})\\.(\\d{4})/.exec(t);"
     + "if(!m){m=/(\\d{2})\\/(\\d{2})\\/(\\d{4})/.exec(document.title||'');}"
     + "return m?(m[1]+'.'+m[2]+'.'+m[3].slice(2)):'';"
     + "}catch(err){return '';}})()";

  /** The address the H2H tab links to (empty if the tab is not there). */
  private static final String H2H_HREF_JS =
      "(function(){try{"
     + "var tabs=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var i=0;i<tabs.length;i++){var t=(tabs[i].innerText||'').trim().toLowerCase();"
     + "if(t==='h2h'){var a=tabs[i].closest('a');if(a&&a.href)return a.href;}}"
     + "return '';}catch(err){return '';}})()";

  /**
   * Clicks every visible "Show more matches" button (the innermost element that has that text,
   * so one button is clicked once). Returns how many it clicked.
   */
  private static final String SHOW_MORE_JS =
      "(function(){"
     + "function norm(x){return (x||'').replace(/\\s+/g,' ').trim().toLowerCase().replace(/[^a-z ]/g,'').trim();}"
     + "var c=document.querySelectorAll('a,button,span,div');var n=0;"
     + "for(var i=0;i<c.length;i++){var e=c[i];"
     + "if(e.offsetParent===null)continue;"
     + "if(norm(e.innerText)!=='show more matches')continue;"
     + "if(e.getElementsByTagName('*').length>=6)continue;"
     + "var inner=false;"
     + "for(var k=0;k<e.children.length;k++){if(norm(e.children[k].innerText)==='show more matches'){inner=true;break;}}"
     + "if(inner)continue;"
     + "e.scrollIntoView();e.click();n++;}"
     + "return String(n);})()";

  /** The visible tabs of the page (the tab row and the sub-tab rows), lower case. */
  private static final String TABS_JS =
      "(function(){var o=[];try{"
     + "var tabs=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var i=0;i<tabs.length;i++){var e=tabs[i];if(e.offsetParent===null)continue;"
     + "o.push((e.innerText||'').trim().replace(/\\s+/g,' ').toLowerCase());}"
     + "}catch(err){}return JSON.stringify(o);})()";

  /**
   * The page text (t) and the tabs that show as selected (s, lower case). If the page does not
   * mark the selected tab, s is empty and the walker goes by the text changing instead.
   */
  private static final String SNAP_SEL_JS =
      "(function(){try{var s=[];"
     + "var tabs=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var i=0;i<tabs.length;i++){var e=tabs[i];"
     + "var a=e.getAttribute('aria-selected');"
     + "var sel=(a==='true')||(e.getAttribute('aria-current')==='true')||(e.getAttribute('data-selected')==='true')"
     + "||(a===null&&/selected/i.test(String(e.className||'')));"
     + "if(sel)s.push((e.innerText||'').trim().replace(/\\s+/g,' ').toLowerCase());}"
     + "return JSON.stringify({t:(document.body?document.body.innerText:''),s:s});"
     + "}catch(err){return JSON.stringify({t:'',s:[]});}})()";

  /**
   * The league table on screen (STANDINGS tab). Written against a saved Flashscore Standings page.
   * Returns rows (how many team rows), sel (the tabs shown as selected), tabs (every visible tab),
   * nd (the page says there is no data), competition (the breadcrumb) and view = { tables: [ {
   * header, rows: [ {rank, team, team_id, mp, w, d, l, g, gf, ga, gd, pts, form (newest first),
   * form_mids, next_mid, match_team, note} ] } ], legend, text }. Columns are named from the
   * page's own header titles; a column it does not know keeps the page's label. The two teams of
   * the main match are the rows the page marks as selected.
   */
  private static final String STANDINGS_JS =
      "(function(){try{"
     + "function norm(s){return (s||'').replace(/\\s+/g,' ').trim();}"
     + "function txt(e){return e?norm(e.innerText||e.textContent):'';}"
     + "function num(s){var t=norm(s).replace(/^\\+/,'');return /^-?\\d+$/.test(t)?parseInt(t,10):t;}"
     + "function midOf(h){var m=/[?&]mid=([A-Za-z0-9]+)/.exec(h||'');return m?m[1]:'';}"
     + "function keyOf(title,label){"
     + "var map={'matches played':'mp','wins':'w','draws':'d','losses':'l','goals':'g','goal difference':'gd','points':'pts'};"
     + "var k=map[norm(title).toLowerCase()];"
     + "if(k)return k;"
     + "k=norm(label||title).toLowerCase().replace(/[^a-z0-9]+/g,'_').replace(/^_+|_+$/g,'');"
     + "return k||'col';}"
     + "var sel=[];var tabsAll=[];"
     + "var tabs=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var i=0;i<tabs.length;i++){var e=tabs[i];if(e.offsetParent===null)continue;"
     + "var nmT=txt(e).toLowerCase();tabsAll.push(nmT);"
     + "var a=e.getAttribute('aria-selected');"
     + "var on=(a==='true')||(e.getAttribute('aria-current')==='true')||(e.getAttribute('data-selected')==='true')||(a===null&&/selected/i.test(String(e.className||'')));"
     + "if(on)sel.push(nmT);}"
     + "var tables=[];var total=0;var texts=[];"
     + "var all=document.querySelectorAll('.ui-table');"
     + "for(var t=0;t<all.length;t++){"
     + "var tb=all[t];"
     + "var hc=tb.querySelectorAll('.ui-table__header .ui-table__headerCell');"
     + "var vk=[];var hl=[];"
     + "for(var h=0;h<hc.length;h++){"
     + "hl.push(txt(hc[h]));"
     + "if(/table__headerCell--(rank|participant|form)/.test(String(hc[h].className||'')))continue;"
     + "vk.push(keyOf(hc[h].getAttribute('title'),txt(hc[h])));}"
     + "var rs=tb.querySelectorAll('.ui-table__body .ui-table__row');"
     + "var rows=[];var lines=[hl.join(' | ')];"
     + "for(var r=0;r<rs.length;r++){"
     + "var row=rs[r];var o={};"
     + "var rk=row.querySelector('.tableCellRank');"
     + "var rt=txt(rk);"
     + "o.rank=num(rt.replace(/\\.$/,''));"
     + "var nm=row.querySelector('.tableCellParticipant__name');"
     + "o.team=txt(nm);"
     + "var th=nm?(nm.getAttribute('href')||''):'';"
     + "var tm=/\\/team\\/[^\\/]+\\/([^\\/?#]+)/.exec(th);"
     + "if(tm)o.team_id=tm[1];"
     + "var vs=row.querySelectorAll('.table__cell--value');var vt=[];"
     + "for(var v=0;v<vs.length;v++){var raw=txt(vs[v]);vt.push(raw);o[v<vk.length?vk[v]:('c'+(v+1))]=num(raw);}"
     + "if(typeof o.g==='string'){var gm=/^(\\d+):(\\d+)$/.exec(o.g);if(gm){o.gf=parseInt(gm[1],10);o.ga=parseInt(gm[2],10);}}"
     + "var fi=row.querySelectorAll('.table__cell--form a.tableCellFormIcon');"
     + "var fs='';var fm=[];var hasForm=fi.length>0;"
     + "for(var f=0;f<fi.length;f++){"
     + "var ba=fi[f].querySelector('[data-testid^=\"wcl-badgeForm\"]');"
     + "var res=txt(ba)||txt(fi[f]);"
     + "var mid=midOf(fi[f].getAttribute('href'));"
     + "if(/tableCellFormIcon--TBD/.test(String(fi[f].className||''))||res==='?'){if(mid)o.next_mid=mid;continue;}"
     + "fs+=res;fm.push(mid);}"
     + "if(hasForm){o.form=fs;o.form_mids=fm;}"
     + "if(/table__row--selected/.test(String(row.className||'')))o.match_team=true;"
     + "var note=rk?norm(rk.getAttribute('title')||''):'';"
     + "if(note)o.note=note;"
     + "rows.push(o);"
     + "lines.push(rt+' '+o.team+' | '+vt.join(' | ')+(hasForm?' | '+fs:''));}"
     + "total+=rows.length;"
     + "tables.push({header:hl,rows:rows});"
     + "texts.push(lines.join('\\n'));}"
     + "var legend=[];var lg=document.querySelectorAll('.tableLegend__row');"
     + "for(var k=0;k<lg.length;k++){var l=txt(lg[k]);if(l&&legend.indexOf(l)<0)legend.push(l);}"
     + "var crumbs=[];var ci=document.querySelectorAll('[data-testid=\"wcl-breadcrumbsItem\"]');"
     + "for(var c=0;c<ci.length;c++){var ct=txt(ci[c]);if(ct)crumbs.push(ct);}"
     + "var nd=false;var root=document.querySelector('.container__livetable')||document.body;"
     + "var tl=(root.innerText||'').split('\\n');"
     + "var re=/\\bno\\b.{0,40}\\b(data|standings?|table|information|available)\\b|not available|unavailable/i;"
     + "for(var q=0;q<tl.length&&!nd;q++){var ln=norm(tl[q]);if(ln&&ln.length<=120&&re.test(ln))nd=true;}"
     + "var text=texts.join('\\n\\n')+(legend.length?'\\n'+legend.join('\\n'):'');"
     + "return JSON.stringify({rows:total,tables:tables.length,sel:sel,tabs:tabsAll,nd:nd,competition:crumbs.join(' > '),view:{tables:tables,legend:legend,text:text}});"
     + "}catch(err){return JSON.stringify({rows:0,tables:0,sel:[],tabs:[],nd:false,competition:'',err:String(err)});}})()";

  /**
   * Clicks a real tab of the page (the tab row, the stats, player stats and H2H sub-tabs) whose
   * visible text is exactly the given text. A heading with the same words is never clicked, so
   * "notfound" means the tab is not on the page.
   */
  private static final String CLICK_TAB_JS =
      "(function(txt){"
     + "var tabs=document.querySelectorAll('[data-testid=\"wcl-tab\"]');"
     + "for(var q=0;q<tabs.length;q++){var te=tabs[q];"
     + "var tt=(te.innerText||'').trim().replace(/\\s+/g,' ').toLowerCase();"
     + "if(tt===txt&&te.offsetParent!==null){te.scrollIntoView();te.click();return 'ok';}}"
     + "return 'notfound';})('__TXT__');";

  /** Clicks the smallest visible element whose visible text is exactly the given text. */
  private static final String CLICK_TEXT_JS =
      "(function(txt){"
     + "var c=document.querySelectorAll('a,button,li,span,div,[role=tab]');"
     + "var best=null;"
     + "for(var i=0;i<c.length;i++){var e=c[i];"
     + "var t=(e.innerText||'').trim().replace(/\\s+/g,' ').toLowerCase();"
     + "if(t!==txt||e.offsetParent===null)continue;"
     + "var n=e.getElementsByTagName('*').length;"
     + "if(!best||n<best.n)best={e:e,n:n};}"
     + "if(!best)return 'notfound';"
     + "best.e.scrollIntoView();best.e.click();return 'ok';})('__TXT__');";

  /**
   * The football matches on the favorites page. Only the match rows of the list itself count (each
   * row has a link of class eventRowLink and a team name on each side). The page footer also holds
   * a "Match results" list of popular matches: those links are NOT favorites and are left out (they
   * are counted in "footer" for the log). A match that is on the page twice is taken once. Matches
   * of other sports are counted in "skipped". If the page ever has no such rows, the finder falls
   * back to every match link outside the footer.
   */
  private static final String FAV_LIST_JS =
      "(function(){try{"
     + "function norm(s){return (s||'').replace(/\\s+/g,' ').trim();}"
     + "function cls(e){var c=e.className;return (c&&c.toString)?c.toString():'';}"
     + "function inFooter(e){var p=e;while(p&&p!==document.body){if(p.tagName==='FOOTER'||/seoFooter/i.test(cls(p)))return true;p=p.parentElement;}return false;}"
     + "var out=[];var seen={};var skipped=0;var foot=0;"
     + "var as=document.querySelectorAll('a.eventRowLink[href*=\"/match/\"]');"
     + "if(as.length===0)as=document.querySelectorAll('[data-event-row] a[href*=\"/match/\"],.event__match a[href*=\"/match/\"]');"
     + "if(as.length===0)as=document.querySelectorAll('a[href*=\"/match/\"]');"
     + "for(var i=0;i<as.length;i++){var a=as[i];var h=a.href||'';"
     + "if(!/\\/match\\/[^\\/?#]+\\/[^\\/?#]+\\/[^\\/?#]+/.test(h))continue;"
     + "if(inFooter(a)){foot++;continue;}"
     + "var m=/[?&]mid=([A-Za-z0-9]+)/.exec(h);var id=m?m[1]:h.split('?')[0];"
     + "if(seen[id])continue;seen[id]=1;"
     + "if(h.indexOf('/match/football/')<0){skipped++;continue;}"
     + "var row=a;for(var d=0;d<8&&row.parentElement;d++){var p=row.parentElement;"
     + "if(p.querySelectorAll('a[href*=\"/match/\"]').length>1)break;row=p;}"
     + "var ev=a.closest?a.closest('.event__match'):null;"
     + "var he=ev?ev.querySelector('.event__homeParticipant'):null;"
     + "var ae=ev?ev.querySelector('.event__awayParticipant'):null;"
     + "out.push({h:h,t:norm(row.innerText||row.textContent).slice(0,160),n:norm(a.getAttribute('aria-label')||''),hn:he?norm(he.innerText||he.textContent):'',an:ae?norm(ae.innerText||ae.textContent):''});}"
     + "var lg=false;var re=/^\\s*(log in|login|sign in)\\s*$/i;"
     + "var tl=(document.body?document.body.innerText:'').split('\\n');"
     + "for(var q=0;q<tl.length&&!lg;q++){if(re.test(tl[q]))lg=true;}"
     + "var le=document.querySelectorAll('a,button,span,div');"
     + "for(var w=0;w<le.length&&!lg;w++){if(le[w].children.length===0&&re.test(le[w].textContent||''))lg=true;}"
     + "return JSON.stringify({rows:out,skipped:skipped,footer:foot,login:lg});"
     + "}catch(err){return JSON.stringify({rows:[],skipped:0,footer:0,login:false,err:String(err)});}})()";

  /** Scrolls to the bottom, so a list that loads while it is scrolled shows all its rows. */
  private static final String FAV_SCROLL_JS =
      "(function(){try{window.scrollTo(0,document.body.scrollHeight);return 'ok';}"
     + "catch(err){return 'err';}})()";

  /** The first words of the page, for the log when no match is found (so the page can be checked). */
  private static final String FAV_DIAG_JS =
      "(function(){try{var t=(document.body?document.body.innerText:'').replace(/\\s+/g,' ').trim();"
     + "return t.slice(0,700);}catch(err){return '';}})()";

  // ---------------------------------------------------------------- state

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final StringBuilder logBuf = new StringBuilder();

  /** Every distinct match to open (a match in two lists is here once). */
  private final List<Rec> recs = new ArrayList<>();
  /** The matches in each list. The same Rec can be in more than one list. */
  private final List<Rec> homeSlots = new ArrayList<>();
  private final List<Rec> awaySlots = new ArrayList<>();
  private final List<Rec> h2hSlots = new ArrayList<>();
  private final List<String> pageNotes = new ArrayList<>();

  /** The link box. It sits on Page 1. */
  private EditText input;
  private Button scrapBtn;
  private TextView badge;
  private TextView statusView;
  private LinearLayout progressPanel;
  private TextView matchLabel;
  private TextView pageName;
  private TextView pagePct;
  private Bar pageBar;
  private LinearLayout counterBox;
  private TextView counterText;
  private TextView counterPct;
  private Bar counterBar;
  private LinearLayout resultPanel;
  private TextView marksView;
  private TextView unavailView;
  private WebView webView;
  private TextView logView;
  private ScrollView scroll;

  // walker state (all touched on the UI thread)
  private volatile boolean walking = false;
  private Runnable onLoaded;
  private int loadToken = 0;
  private int openToken = 0;
  private boolean awaitingReady = false;
  private String mid = "";
  /** True once the mid is known, or once it has been looked for in the lists (link had no ?mid=). */
  private boolean midChecked = false;
  private String matchUrl = "";
  /** True once this attempt has opened the H2H page by its address. */
  private boolean h2hDirectTried = false;
  private Rec mainRec;
  private int totalSlots = 0;
  private int doneSlots = 0;
  private String homeName = "Home";
  private String awayName = "Away";
  private boolean loadFailed = false;
  private int retryPass = 0;
  private int capturedBefore = -1;
  private String homeLeague = "";
  private String awayLeague = "";

  // favorites mode (all touched on the UI thread)
  private boolean favMode = false;
  private boolean favStop = false;
  /** True while the favorites page itself is loading (it has no match tab row). */
  private boolean favListLoad = false;
  /** True after Open on the favorites page (the page has no match tab row to wait for). */
  private boolean openingFav = false;
  private final List<Fav> favQueue = new ArrayList<>();
  private int favIndex = 0;
  private JSONArray favResults = new JSONArray();
  private final List<String> favLines = new ArrayList<>();
  private final List<String> favNotes = new ArrayList<>();
  private final StringBuilder favUnavail = new StringBuilder();
  private int favCompleteCount = 0;

  // the last saved result, for the Download button
  private String lastJson = "";
  private String lastName = "";
  private Uri lastSavedUri;

  /** One match of the favorites page. */
  private static class Fav {
    String url = "";
    String mid = "";
    String row = "";
    /** "Home - Away" as the favorites page itself writes it. */
    String name = "";
  }

  /** One match page (the main match or one of the matches from the H2H tab). */
  private static class Rec {
    String mid = "";
    String url = "";
    String rowText = "";
    final List<String> groups = new ArrayList<>();   // home, away, h2h
    JSONObject tabs = new JSONObject();
    boolean summaryOk = false;
    boolean emptyFound = false;
    boolean done = false;
    boolean complete = false;
    final List<String> missing = new ArrayList<>();  // tab not in the tab row
    final List<String> emptyTabs = new ArrayList<>(); // tab there, no data
    /** Each tab by name: captured, empty (came back blank), nodata (the page says none) or missing. */
    final Map<String, String> state = new LinkedHashMap<>();
    final List<String> tabRow = new ArrayList<>();   // the tabs the page shows, lower case
    boolean played = true;     // false only for a main match that has not been played yet
    boolean retry = false;     // true once the app has gone back to this page
    boolean counted = false;
    int passes = 1;
  }

  /** A thin progress bar: a filled part and the rest, sized by weight. */
  private static class Bar {
    LinearLayout track;
    View fill;
    View rest;
  }

  private interface Cb {
    void run(String s);
  }

  private interface Flag {
    void run(boolean ok);
  }

  /** Result of reading a tab: found is false when the tab is not on the page. */
  private interface TabCb {
    void run(boolean found, String raw);
  }

  private interface Grown {
    void run(JSONObject o, boolean grew);
  }

  /** The state of one "click a tab and wait for its data". */
  private static class TabPoll {
    String txt = "";
    int before;
    int maxTries = 40;
    boolean requireChange;
    boolean changed;
    int tries;
    int stable;
    int lastHash = -1;
    int clicks = 1;
  }

  /** The state of one "open a view of the league table and wait for its rows". */
  private static class StandPoll {
    String view = "";
    /** The text of the view read before this one: the new table must differ from it. */
    String prevSig = "";
    int tries;
    int stable;
    int lastHash = -1;
    int clicks;
  }

  // ---------------------------------------------------------------- screen

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (getActionBar() != null) getActionBar().hide();
    if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(BLACK);

    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(0x00000000);
    root.setPadding(dp(16), dp(8), dp(16), dp(12));

    root.addView(caption("Page 2 \u00b7 Flashscore"), fullWidth(dp(10)));

    // buttons: Open + Scrap on one row, Download + Clear on the next
    scrapBtn = makePill("Scrap all", v -> {
      if (walking) stopWalk();
      else startWalk();
    });
    root.addView(buttonRow(makePill("Open", v -> openUrl()), scrapBtn), fullWidth(0));

    FrameLayout downloadWrap = new FrameLayout(this);
    downloadWrap.addView(makePill("Download", v -> {
      badge.setVisibility(View.GONE);
      downloadFile();
    }), new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
    badge = new TextView(this);
    badge.setText("1");
    badge.setTextColor(WHITE);
    badge.setTextSize(13f);
    badge.setGravity(Gravity.CENTER);
    badge.setPadding(0, 0, 0, 0);
    badge.setBackground(rounded(RED, dp(11)));
    badge.setVisibility(View.GONE);
    downloadWrap.addView(badge, new FrameLayout.LayoutParams(
        dp(22), dp(22), Gravity.END | Gravity.TOP));
    root.addView(buttonRow(downloadWrap, makePill("Clear", v -> clearAll())), fullWidth(0));

    // Login: a big browser where you type your own Flashscore login. Load file: a saved Flashscore file.
    loginBtn = makePill("Login", v -> loginTap());
    root.addView(buttonRow(loginBtn, makePill("Load file", v -> pickFile(REQ_FLASH, true))), fullWidth(dp(14)));

    // the current step, in plain words
    statusView = new TextView(this);
    statusView.setText("Ready. Tap Login to log in to Flashscore (once), then Scrap all. (Or Load file.)");
    statusView.setTextColor(GREEN);
    statusView.setTextSize(17f);
    root.addView(statusView, fullWidth(dp(12)));

    // progress: only while scraping. The page being scraped and its percentage, then the
    // match counter once the H2H page has been read.
    progressPanel = new LinearLayout(this);
    progressPanel.setOrientation(LinearLayout.VERTICAL);
    progressPanel.setVisibility(View.GONE);

    matchLabel = new TextView(this);
    matchLabel.setTextColor(GREEN_HINT);
    matchLabel.setTextSize(14f);
    progressPanel.addView(matchLabel, fullWidth(dp(8)));

    LinearLayout pageRow = new LinearLayout(this);
    pageRow.setOrientation(LinearLayout.HORIZONTAL);
    pageName = new TextView(this);
    pageName.setTextColor(GREEN);
    pageName.setTextSize(20f);
    pageName.setTypeface(Typeface.DEFAULT_BOLD);
    pageRow.addView(pageName, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    pagePct = new TextView(this);
    pagePct.setTextColor(GREEN);
    pagePct.setTextSize(20f);
    pagePct.setTypeface(Typeface.DEFAULT_BOLD);
    pageRow.addView(pagePct, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    progressPanel.addView(pageRow, fullWidth(dp(4)));
    pageBar = makeBar();
    progressPanel.addView(pageBar.track, barParams(dp(16)));

    counterBox = new LinearLayout(this);
    counterBox.setOrientation(LinearLayout.VERTICAL);
    counterBox.setVisibility(View.GONE);
    LinearLayout counterRow = new LinearLayout(this);
    counterRow.setOrientation(LinearLayout.HORIZONTAL);
    counterText = new TextView(this);
    counterText.setTextColor(GREEN);
    counterText.setTextSize(20f);
    counterText.setTypeface(Typeface.DEFAULT_BOLD);
    counterRow.addView(counterText, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    counterPct = new TextView(this);
    counterPct.setTextColor(GREEN);
    counterPct.setTextSize(20f);
    counterPct.setTypeface(Typeface.DEFAULT_BOLD);
    counterRow.addView(counterPct, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    counterBox.addView(counterRow, fullWidth(dp(4)));
    counterBar = makeBar();
    counterBox.addView(counterBar.track, barParams(dp(8)));
    progressPanel.addView(counterBox, fullWidth(0));
    root.addView(progressPanel, fullWidth(dp(8)));

    // result: only when a scrap has ended
    resultPanel = new LinearLayout(this);
    resultPanel.setOrientation(LinearLayout.VERTICAL);
    resultPanel.setVisibility(View.GONE);
    marksView = new TextView(this);
    marksView.setTextColor(GREEN);
    marksView.setTextSize(18f);
    marksView.setTypeface(Typeface.MONOSPACE);
    resultPanel.addView(marksView, fullWidth(dp(14)));
    unavailView = new TextView(this);
    unavailView.setTextColor(GREEN_HINT);
    unavailView.setTextSize(14f);
    unavailView.setTextIsSelectable(true);
    resultPanel.addView(unavailView, fullWidth(0));
    root.addView(resultPanel, fullWidth(dp(8)));

    p2Summary = new TextView(this);
    p2Summary.setTextColor(GREEN);
    p2Summary.setTextSize(16f);
    root.addView(p2Summary, fullWidth(dp(8)));

    // the browser: hidden until Open or Scrap, then small and dimmed
    webView = new WebView(this);
    WebSettings s = webView.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
    CookieManager.getInstance().setAcceptCookie(true);
    CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
    webView.setWebViewClient(new WebViewClient() {
      @Override
      public void onReceivedError(WebView view, WebResourceRequest request,
                    WebResourceError error) {
        super.onReceivedError(view, request, error);
        if (walking && onLoaded != null && request != null && request.isForMainFrame()) {
          loadFailed = true;
          final int token = loadToken;
          final String failed = request.getUrl().toString();
          log("   the page gave an error, loading it again in 4 s");
          ui.postDelayed(() -> {
            if (walking && token == loadToken && onLoaded != null) {
              loadFailed = false;
              webView.loadUrl(failed);
            }
          }, 4000);
        }
      }

      @Override
      public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (!walking && !"about:blank".equals(url)) log("Loaded: " + url);
        if (!walking && awaitingReady && !"about:blank".equals(url)) {
          awaitingReady = false;
          final int token = openToken;
          status("Page loaded. Waiting for it to be ready...");
          ui.postDelayed(() -> pollOpen(token, 0, -1, 0), 1000);
        }
        if (walking && onLoaded != null && !loadFailed) {
          final Runnable r = onLoaded;
          onLoaded = null;
          ui.postDelayed(() -> {
            if (walking) r.run();
          }, 2500);
        }
      }
    });
    LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(160));
    wlp.topMargin = dp(12);
    root.addView(webView, wlp);
    webView.setVisibility(View.GONE);

    // log: fixed height, so it is never squeezed out of the screen
    scroll = new ScrollView(this);
    logView = new TextView(this);
    logView.setTextSize(12f);
    logView.setTextColor(GREEN);
    logView.setTextIsSelectable(true);
    scroll.addView(logView);
    root.addView(scroll, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(200)));

    // the two pages, the wordmark and the background; page 2 is the walker built above
    buildShell(root);
    registerBack();

    // Android 13+ asks before a notification can show.
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
        != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
    }

    // A link sent with another app's Share button: Flashscore links start the walk,
    // anything else just opens.
    Intent in = getIntent();
    if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
      String shared = in.getStringExtra(Intent.EXTRA_TEXT);
      if (shared != null) {
        input.setText(shared);
        goTo(2);
        log("Received shared text:\n" + shared);
        if (shared.contains("flashscore.") && shared.contains("mid=")) {
          startWalk();
        } else {
          openUrl();
        }
      }
    }
  }

  @Override
  public void onBackPressed() {
    handleBack();
  }

  /** Back: inside the Flashscore browser first, then one page back, and on page 1 it leaves the app. */
  private void handleBack() {
    if (curPage == 2 && webView != null && webView.getVisibility() == View.VISIBLE
        && webView.canGoBack() && !walking) {
      webView.goBack();
    } else if (curPage > 1) {
      if (walking) {
        Toast.makeText(this, "Something is running. Wait or tap Stop first.", Toast.LENGTH_SHORT).show();
      } else {
        goTo(curPage - 1);
      }
    } else {
      finish();
    }
  }

  /**
   * Android 13+ with the new back gesture: the same rules as above. Written with reflection so the
   * app builds with any compile SDK; if anything here fails, the old back key path still works.
   */
  private void registerBack() {
    try {
      if (Build.VERSION.SDK_INT < 33) return;
      final Class<?> dispC = Class.forName("android.window.OnBackInvokedDispatcher");
      final Class<?> cbC = Class.forName("android.window.OnBackInvokedCallback");
      Object disp = Activity.class.getMethod("getOnBackInvokedDispatcher").invoke(this);
      Object cb = Proxy.newProxyInstance(cbC.getClassLoader(), new Class<?>[] {cbC},
          (proxy, method, args) -> {
            String n = method.getName();
            if ("onBackInvoked".equals(n)) {
              ui.post(() -> handleBack());
              return null;
            }
            if ("hashCode".equals(n)) return System.identityHashCode(proxy);
            if ("equals".equals(n)) return proxy == args[0];
            if ("toString".equals(n)) return "BackCallback";
            return null;
          });
      dispC.getMethod("registerOnBackInvokedCallback", int.class, cbC).invoke(disp, 0, cb);
    } catch (Throwable t) {
      // the old back key path still works
    }
  }

  @Override
  protected void onPause() {
    super.onPause();
    try {
      CookieManager.getInstance().flush();     // the Flashscore login stays
    } catch (Exception e) {
      // nothing to do
    }
  }

  // ================================================================ the two pages
  //
  //  Page 1  one Flashscore match link, or the SportyBet file (the list of matches)
  //  Page 2  the walker below: Scrap (one link) or Scrap all (your Flashscore favorites)
  //
  // The BABAYAGA wordmark at the top is the home key. The background is the flaming football.

  private static final int REQ_SPORTY = 21;
  private static final int REQ_FLASH = 22;
  private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

  private final ScrollView[] pages = new ScrollView[3];
  private int curPage = 1;

  private List<Core.SMatch> sporty = new ArrayList<>();
  /** Matches found in the saved Flashscore file(s) picked with Load file. */
  private int loadedMatches = 0;

  private ImageView bgView;
  private TextView p1Status;
  private TextView p1List;
  private Button p1Next;
  private TextView p2Summary;
  private Button loginBtn;
  private boolean loginMode = false;

  // ---------------------------------------------------------------- shell: background, wordmark, pages

  private void buildShell(LinearLayout page2Root) {
    FrameLayout shell = new FrameLayout(this);
    shell.setBackgroundColor(BLACK);

    bgView = new ImageView(this);
    bgView.setScaleType(ImageView.ScaleType.FIT_CENTER);   // the whole ball, centred, black around it
    shell.addView(bgView, new FrameLayout.LayoutParams(MATCH, MATCH));
    loadBackground();
    View dim = new View(this);
    dim.setBackgroundColor(0x8C000000);
    shell.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);

    // the wordmark: top centre of every page, the home key on every page but the first
    FrameLayout head = new FrameLayout(this);
    head.setPadding(dp(16), dp(10), dp(16), dp(4));
    Bitmap wm = loadAssetBitmap("babayaga_wordmark.png", 1100);
    if (wm != null) {
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(wm);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
      head.addView(iv, new FrameLayout.LayoutParams(MATCH, dp(60), Gravity.CENTER));
    } else {
      TextView t = new TextView(this);
      t.setText("BABAYAGA");
      t.setTextColor(GREEN);
      t.setTextSize(30f);
      t.setGravity(Gravity.CENTER);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      head.addView(t, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
    }
    head.setOnClickListener(v -> goHome());
    col.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

    FrameLayout content = new FrameLayout(this);
    pages[1] = scrolled(buildPage1());
    pages[2] = scrolled(page2Root);
    for (int i = 1; i <= 2; i++) {
      pages[i].setVisibility(i == 1 ? View.VISIBLE : View.GONE);
      content.addView(pages[i], new FrameLayout.LayoutParams(MATCH, MATCH));
    }
    col.addView(content, new LinearLayout.LayoutParams(MATCH, 0, 1f));
    shell.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));
    setContentView(shell);
  }

  private ScrollView scrolled(View v) {
    ScrollView s = new ScrollView(this);
    s.setBackgroundColor(0x00000000);
    s.addView(v);
    return s;
  }

  /** The flaming football (assets/babayaga_bg.gif), tinted neon green. No file: plain black. */
  private void loadBackground() {
    try {
      if (Build.VERSION.SDK_INT >= 28) {
        loadAnimatedBackground();
      } else {
        Bitmap b = loadAssetBitmap("babayaga_bg.gif", 1000);
        if (b != null) {
          bgView.setImageBitmap(b);
          bgView.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
        }
      }
    } catch (Throwable t) {
      log("No background picture: " + t);
    }
  }

  /** Android 9+: the GIF plays (the ball rolls, the flames move). */
  private void loadAnimatedBackground() throws Exception {
    ImageDecoder.Source src = ImageDecoder.createSource(getAssets(), "babayaga_bg.gif");
    Drawable d = ImageDecoder.decodeDrawable(src);
    d.setColorFilter(GREEN, PorterDuff.Mode.MULTIPLY);
    bgView.setImageDrawable(d);
    if (d instanceof AnimatedImageDrawable) {
      AnimatedImageDrawable ad = (AnimatedImageDrawable) d;
      ad.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
      ad.start();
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

  private void goTo(int n) {
    curPage = n;
    for (int i = 1; i <= 2; i++) pages[i].setVisibility(i == n ? View.VISIBLE : View.GONE);
    pages[n].scrollTo(0, 0);
    if (n == 2) enterPage2();
  }

  private void goHome() {
    if (curPage == 1) return;
    if (walking) {
      Toast.makeText(this, "Something is running. Wait or tap Stop first.", Toast.LENGTH_SHORT).show();
      return;
    }
    goTo(1);
  }

  // ---------------------------------------------------------------- small view helpers

  private TextView caption(String s) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(GREEN);
    t.setTextSize(22f);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  private TextView body(String s, float size, boolean mono) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(GREEN);
    t.setTextSize(size);
    if (mono) t.setTypeface(Typeface.MONOSPACE);
    t.setTextIsSelectable(true);
    return t;
  }

  private LinearLayout pageBox() {
    LinearLayout c = new LinearLayout(this);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setPadding(dp(16), dp(8), dp(16), dp(16));
    return c;
  }

  // ---------------------------------------------------------------- files

  private void pickFile(int req, boolean multi) {
    try {
      Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
      i.addCategory(Intent.CATEGORY_OPENABLE);
      i.setType("*/*");
      if (multi) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
      startActivityForResult(i, req);
    } catch (Exception e) {
      Toast.makeText(this, "Could not open the file picker: " + e, Toast.LENGTH_LONG).show();
    }
  }

  @Override
  protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (res != RESULT_OK || data == null) return;
    final List<Uri> uris = new ArrayList<>();
    if (data.getClipData() != null) {
      for (int k = 0; k < data.getClipData().getItemCount(); k++) {
        uris.add(data.getClipData().getItemAt(k).getUri());
      }
    } else if (data.getData() != null) {
      uris.add(data.getData());
    }
    if (uris.isEmpty()) return;
    if (req == REQ_SPORTY) loadSporty(uris.get(0));
    else if (req == REQ_FLASH) loadFlash(uris);
  }

  private String readText(Uri uri) throws Exception {
    InputStream in = getContentResolver().openInputStream(uri);
    if (in == null) throw new IllegalStateException("cannot open the file");
    ByteArrayOutputStream bo = new ByteArrayOutputStream();
    byte[] buf = new byte[65536];
    int n;
    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
    in.close();
    return new String(bo.toByteArray(), StandardCharsets.UTF_8);
  }

  // ---------------------------------------------------------------- page 1: one link or the SportyBet file

  private View buildPage1() {
    LinearLayout c = pageBox();
    c.addView(caption("Page 1 \u00b7 Link or SportyBet"), fullWidth(dp(10)));
    c.addView(body("Paste ONE Flashscore match link, or choose the SportyBet file. Then tap Next.", 16f, false),
        fullWidth(dp(14)));

    // link box: a long pill with a neon green ring
    input = new EditText(this);
    input.setHint("Paste one Flashscore match link");
    input.setHintTextColor(GREEN_HINT);
    input.setTextColor(GREEN);
    input.setTextSize(16f);
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    input.setSingleLine(true);
    input.setGravity(Gravity.CENTER_VERTICAL);
    input.setPadding(dp(22), dp(12), dp(22), dp(12));
    input.setBackground(pill(BLACK, GREEN, dp(30)));
    input.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence t, int a, int b, int n) {
        // nothing to do
      }

      @Override
      public void onTextChanged(CharSequence t, int a, int b, int n) {
        // nothing to do
      }

      @Override
      public void afterTextChanged(Editable e) {
        updateP1Next();
        refreshScrapLabel();
      }
    });
    c.addView(input, fullWidth(dp(14)));

    c.addView(makePill("Choose SportyBet file", v -> pickFile(REQ_SPORTY, false)), fullWidth(dp(14)));
    p1Status = body("No link and no file yet.", 17f, false);
    c.addView(p1Status, fullWidth(dp(10)));
    p1List = body("", 12f, true);
    c.addView(p1List, fullWidth(dp(14)));
    p1Next = makePill("Next  \u203A", v -> goTo(2));
    p1Next.setVisibility(View.GONE);
    c.addView(p1Next, fullWidth(dp(20)));
    return c;
  }

  /** True when the link box holds a link. */
  private boolean hasLink() {
    return input != null && Pattern.compile("https?://\\S+").matcher(input.getText().toString()).find();
  }

  /** Next shows when there is a link or a SportyBet file: either one is enough. */
  private void updateP1Next() {
    if (p1Next == null) return;
    p1Next.setVisibility(hasLink() || !sporty.isEmpty() ? View.VISIBLE : View.GONE);
  }

  /** The Page 2 button: Stop while walking, Scrap for a link, Scrap all for the favorites. */
  private void refreshScrapLabel() {
    if (scrapBtn == null) return;
    scrapBtn.setText(walking ? "Stop" : (hasLink() ? "Scrap" : "Scrap all"));
  }

  /** Page 2 opens: the button and the first line say what Scrap will do. */
  private void enterPage2() {
    refreshScrapLabel();
    if (!walking && statusView != null) {
      statusView.setText(hasLink()
          ? "Link ready. Tap Open to look at the page, or Scrap to walk this match."
          : "Tap Login to log in to Flashscore (once), then Scrap all to walk your favorites.");
    }
  }

  private void loadSporty(final Uri uri) {
    p1Status.setText("Reading the file...");
    new Thread(() -> {
      try {
        final List<Core.SMatch> list = Core.parseSporty(readText(uri));
        ui.post(() -> onSportyLoaded(list));
      } catch (final Throwable t) {
        ui.post(() -> {
          p1Status.setText("Could not read this file: " + t.getMessage());
          p1List.setText("");
          updateP1Next();
        });
      }
    }).start();
  }

  private void onSportyLoaded(List<Core.SMatch> list) {
    sporty = list;
    StringBuilder sb = new StringBuilder();
    int mk = 0;
    for (Core.SMatch m : list) {
      mk += m.markets.size();
      sb.append(String.format(Locale.US, "%2d. %s v %s\n    %s \u00b7 %s %s \u00b7 %d markets\n",
          m.no, m.home, m.away, m.league, m.date, m.time, m.markets.size()));
    }
    p1List.setText(sb.toString());
    if (list.isEmpty()) {
      p1Status.setText("No match found in this file.");
    } else {
      p1Status.setText(list.size() + " match" + (list.size() == 1 ? "" : "es") + " loaded \u2713  (" + mk
          + " market lines). Page 2 will walk your Flashscore favorites (Scrap all).");
      input.setText("");   // a file instead of a link: the link box is emptied
    }
    updateP1Next();
    refreshScrapLabel();
  }

  // ---------------------------------------------------------------- page 2 additions: login and saved file

  /** Login: the Flashscore page in a big browser, where you type your login yourself. */
  private void loginTap() {
    if (walking) {
      status("A scrap is running. Tap Stop first.");
      return;
    }
    if (!loginMode) {
      loginMode = true;
      loginBtn.setText("Login done");
      input.setText("");
      refreshScrapLabel();
      openingFav = true;
      openToken++;
      awaitingReady = false;
      status("Log in inside the page below (tap the page, type your email and password). "
          + "When your favorites show, tap Login done.");
      showBrowserFull();
      // the page scrolls inside the browser while you log in, not the screen behind it
      webView.setOnTouchListener((v, e) -> {
        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
        return false;
      });
      webView.loadUrl(FAV_URL);
      webView.requestFocus();
    } else {
      resetLogin();
      CookieManager.getInstance().flush();
      openUrl();
    }
  }

  private void resetLogin() {
    loginMode = false;
    if (loginBtn != null) loginBtn.setText("Login");
    if (webView != null) webView.setOnTouchListener(null);
  }

  private void showBrowserFull() {
    webView.setVisibility(View.VISIBLE);
    webView.setAlpha(1f);
    int h = getResources().getDisplayMetrics().heightPixels - dp(200);
    setBrowserHeight(Math.max(dp(360), h));
    pages[2].post(() -> pages[2].scrollTo(0, Math.max(0, webView.getTop() - dp(8))));
  }

  /** Load file: a saved Flashscore file (favorites file or walker files). Its matches are counted. */
  private void loadFlash(final List<Uri> uris) {
    if (walking) {
      status("A scrap is running. Tap Stop first.");
      return;
    }
    status("Reading " + uris.size() + " file" + (uris.size() == 1 ? "" : "s") + "...");
    new Thread(() -> {
      int matches = 0;
      int files = 0;
      final StringBuilder err = new StringBuilder();
      for (Uri u : uris) {
        try {
          JSONObject o = new JSONObject(readText(u));
          JSONArray ms = o.optJSONArray("matches");
          matches += ms != null ? ms.length() : (o.has("main_match") ? 1 : 0);
          files++;
        } catch (Throwable t) {
          err.append("A file could not be read: ").append(t.getMessage()).append(". ");
        }
      }
      final int m = matches;
      final int f = files;
      ui.post(() -> {
        loadedMatches = m;
        updateP2Summary();
        status(err + "" + m + " Flashscore match" + (m == 1 ? "" : "es") + " in " + f + " file"
            + (f == 1 ? "" : "s") + ".");
      });
    }).start();
  }

  private void updateP2Summary() {
    p2Summary.setText(loadedMatches <= 0 ? ""
        : loadedMatches + " Flashscore match" + (loadedMatches == 1 ? "" : "es") + " loaded from file.");
  }

  // ---------------------------------------------------------------- theme helpers

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable pill(int fill, int stroke, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(fill);
    g.setCornerRadius(radius);
    g.setStroke(dp(2), stroke);
    return g;
  }

  private GradientDrawable rounded(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setColor(color);
    g.setCornerRadius(radius);
    return g;
  }

  /** A green-outline pill with green text and no fill. */
  private Button makePill(String label, View.OnClickListener l) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextColor(GREEN);
    b.setTextSize(16f);
    b.setBackground(pill(0x00000000, GREEN, dp(22)));
    b.setMinHeight(dp(46));
    b.setOnClickListener(l);
    return b;
  }

  private LinearLayout buttonRow(View left, View right) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    addWeighted(row, left);
    addWeighted(row, right);
    return row;
  }

  private void addWeighted(LinearLayout row, View v) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    lp.setMargins(dp(5), 0, dp(5), dp(10));
    row.addView(v, lp);
  }

  private LinearLayout.LayoutParams fullWidth(int bottomMargin) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    lp.bottomMargin = bottomMargin;
    return lp;
  }

  private LinearLayout.LayoutParams barParams(int bottomMargin) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(8));
    lp.bottomMargin = bottomMargin;
    return lp;
  }

  private Bar makeBar() {
    Bar b = new Bar();
    b.track = new LinearLayout(this);
    b.track.setOrientation(LinearLayout.HORIZONTAL);
    b.track.setWeightSum(100f);
    b.track.setBackground(rounded(GREEN_DIM, dp(4)));
    b.fill = new View(this);
    b.fill.setBackground(rounded(GREEN, dp(4)));
    b.rest = new View(this);
    b.track.addView(b.fill, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.MATCH_PARENT, 0f));
    b.track.addView(b.rest, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.MATCH_PARENT, 100f));
    return b;
  }

  private void setBar(Bar b, int pct) {
    int p = Math.max(0, Math.min(100, pct));
    ((LinearLayout.LayoutParams) b.fill.getLayoutParams()).weight = p;
    ((LinearLayout.LayoutParams) b.rest.getLayoutParams()).weight = 100 - p;
    b.track.requestLayout();
  }

  /** The browser sits small and dimmed while a page loads or a scrape runs. */
  private void showBrowser() {
    webView.setVisibility(View.VISIBLE);
    webView.setAlpha(0.35f);
    setBrowserHeight(dp(160));
  }

  /** The browser big and bright: for looking at the favorites page and logging in to Flashscore. */
  private void showBrowserBig() {
    webView.setVisibility(View.VISIBLE);
    webView.setAlpha(1f);
    setBrowserHeight(dp(430));
  }

  private void setBrowserHeight(int px) {
    android.view.ViewGroup.LayoutParams lp = webView.getLayoutParams();
    if (lp != null && lp.height != px) {
      lp.height = px;
      webView.setLayoutParams(lp);
    }
  }

  /** The match label; in favorites mode it also says which favorite this is. */
  private void setLabel(String s) {
    if (favMode && !favQueue.isEmpty()) {
      s = "Favorite " + (favIndex + 1) + " / " + favQueue.size() + "  ·  " + s;
    }
    matchLabel.setText(s);
  }

  /** Shows a message in the status line and in the log. */
  private void status(final String msg) {
    ui.post(() -> statusView.setText(msg));
    log(msg);
  }

  /** The page being scraped and how far along it is. Shows only while scraping. */
  private void showPage(String name, int done, int total) {
    int pct = total <= 0 ? 0 : Math.min(100, done * 100 / total);
    progressPanel.setVisibility(View.VISIBLE);
    pageName.setText(name);
    pagePct.setText(pct + "%");
    setBar(pageBar, pct);
  }

  private void updateCounter() {
    counterBox.setVisibility(View.VISIBLE);
    int pct = totalSlots <= 0 ? 0 : Math.min(100, doneSlots * 100 / totalSlots);
    counterText.setText("Matches " + doneSlots + " / " + totalSlots);
    counterPct.setText(pct + "%");
    setBar(counterBar, pct);
  }

  private void resetPanels() {
    progressPanel.setVisibility(View.GONE);
    counterBox.setVisibility(View.GONE);
    resultPanel.setVisibility(View.GONE);
    matchLabel.setText("");
    setBar(pageBar, 0);
    setBar(counterBar, 0);
  }

  // ---------------------------------------------------------------- buttons

  /** Loads the link and says when the page is ready for scrap. */
  private void openUrl() {
    if (walking) {
      status("A scrap is running. Tap Stop first.");
      return;
    }
    String text = input.getText().toString();
    Matcher m = Pattern.compile("https?://\\S+").matcher(text);
    String url;
    if (m.find()) {
      url = m.group();
      openingFav = false;
      status("Opening the page...");
      showBrowser();
    } else {
      url = FAV_URL;
      openingFav = true;
      status("Opening your Flashscore favorites...");
      showBrowserBig();
    }
    openToken++;
    awaitingReady = true;
    webView.loadUrl(url);
  }

  /** After Open: waits until the page stops changing, then says it is ready for scrap. */
  private void pollOpen(final int token, final int tries, final int lastHash, final int stable) {
    if (token != openToken || walking) return;
    webView.evaluateJavascript(READY_JS, v -> {
      if (token != openToken || walking) return;
      JSONObject o = parseOrEmpty(unquote(v));
      final int h = o.optInt("h");
      int n = o.optInt("n");
      boolean tabsShown = o.optBoolean("tabs") || (openingFav && n > 150);
      if (!tabsShown) webView.evaluateJavascript(CONSENT_JS, null);
      if (o.optBoolean("age")) {
        log("Age check on screen: answering YES");
        webView.evaluateJavascript(clickText("yes"), null);
        ui.postDelayed(() -> pollOpen(token, tries + 1, -1, 0), 1000);
        return;
      }
      final int nextStable = (tabsShown && n > 0 && h == lastHash) ? stable + 1 : 0;
      if (nextStable >= 4) {
        if (openingFav) {
          reportFavorites();
        } else {
          status("Page ready ✓  Tap Scrap to start.");
        }
        return;
      }
      if (tries >= 60) {
        status("The page opened but did not settle. You can still tap Scrap.");
        return;
      }
      ui.postDelayed(() -> pollOpen(token, tries + 1, h, nextStable), 500);
    });
  }

  /** After Open on the favorites page: says how many football matches are on it. */
  private void reportFavorites() {
    webView.evaluateJavascript(FAV_LIST_JS, v -> {
      JSONObject o = parseOrEmpty(unquote(v));
      JSONArray rows = o.optJSONArray("rows");
      int n = rows == null ? 0 : rows.length();
      if (n > 0) {
        status("Favorites ready ✓  " + n + " football match" + (n == 1 ? "" : "es")
            + " on the page. Tap Scrap all to walk them.");
      } else {
        status("No football match found on this page. If you are not logged in to Flashscore, "
            + "tap Login, log in, then tap Login done.");
        webView.evaluateJavascript(FAV_DIAG_JS, d -> log("Page text starts: " + unquote(d)));
      }
    });
  }

  /**
   * Download: the file is saved to Downloads as soon as the walk finishes, so this only
   * confirms it (or saves it again if that first save failed). No share sheet.
   */
  private void downloadFile() {
    if (lastJson.isEmpty()) {
      status("Nothing to download yet. Tap Scrap first.");
      return;
    }
    if (lastSavedUri != null) {
      status("Already in Downloads: " + lastName);
      return;
    }
    saveToDownloads(lastName, lastJson);
    if (lastSavedUri != null) {
      status("Saved to Downloads: " + lastName);
    } else {
      status("Could not save to Downloads. Check the log.");
    }
  }

  /** Clears the link box, the log, the progress and the browser. Stops a running scrape first. */
  private void clearAll() {
    if (walking) stopWalk();
    openToken++;
    awaitingReady = false;
    input.setText("");
    refreshScrapLabel();
    synchronized (logBuf) {
      logBuf.setLength(0);
    }
    logView.setText("");
    resetData();
    lastJson = "";
    lastName = "";
    lastSavedUri = null;
    favMode = false;
    favStop = false;
    favListLoad = false;
    openingFav = false;
    resetFav();
    resetLogin();
    loadedMatches = 0;
    updateP2Summary();
    badge.setVisibility(View.GONE);
    resetPanels();
    webView.loadUrl("about:blank");
    webView.setVisibility(View.GONE);
    status("Cleared. Tap Login (once), then Scrap all. (Or paste a link on Page 1.)");
  }

  private void resetData() {
    recs.clear();
    homeSlots.clear();
    awaySlots.clear();
    h2hSlots.clear();
    pageNotes.clear();
    mainRec = null;
    totalSlots = 0;
    doneSlots = 0;
    homeName = "Home";
    awayName = "Away";
    retryPass = 0;
    capturedBefore = -1;
    homeLeague = "";
    awayLeague = "";
  }

  // ---------------------------------------------------------------- the walker

  private void startWalk() {
    if (walking) {
      status("Already scrapping. Tap Stop first.");
      return;
    }
    String text = input.getText().toString();
    Matcher u = Pattern.compile("https?://\\S+").matcher(text);
    if (!u.find()) {
      startFavorites();
      return;
    }
    favMode = false;
    openingFav = false;
    matchUrl = baseMatchUrl(u.group());
    if (!matchUrl.equals(u.group())) log("The link was a tab of the match. Starting from the match page: " + matchUrl);
    Matcher mm = Pattern.compile("[?&]mid=([A-Za-z0-9]+)").matcher(matchUrl);
    if (!matchUrl.contains("flashscore.")) {
      status("Scrap needs a Flashscore match link that has ?mid= in it.");
      return;
    }
    // A link without ?mid= is accepted: the mid is taken from the H2H lists (see takeMidFrom).
    mid = mm.find() ? mm.group(1) : "";
    midChecked = !mid.isEmpty();

    openToken++;
    awaitingReady = false;
    resetData();
    mainRec = new Rec();
    mainRec.mid = mid;
    mainRec.url = matchUrl;
    resetLogin();
    badge.setVisibility(View.GONE);
    resetPanels();

    walking = true;
    scrapBtn.setText("Stop");
    showBrowser();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    matchLabel.setText("Main match");
    showPage("Opening the page", 0, 1);
    status("Scrap started" + (mid.isEmpty() ? "" : " for " + mid)
        + ". Keep the app open until it says done.");
    loadThen(matchUrl, this::walkMain);
  }

  private void stopWalk() {
    if (!walking) {
      status("Not scrapping.");
      return;
    }
    status("Stopped by you. Saving what was collected so far.");
    if (favMode) favStop = true;
    finishWalk(false);
  }

  // ---- loading a page

  /**
   * Loads a page and runs next once it has loaded. A page that does not load (no signal, an
   * error, a hang) is loaded again and again until it does, or until Stop is tapped.
   */
  private void loadThen(final String url, final Runnable next) {
    if (!walking) return;
    final int token = ++loadToken;
    onLoaded = next;
    loadFailed = false;
    loadAttempt(url, token, 0);
  }

  private void loadAttempt(final String url, final int token, final int attempt) {
    if (!walking || token != loadToken || onLoaded == null) return;
    if (attempt > 0) log("   the page did not load, loading it again (try " + (attempt + 1) + ")");
    loadFailed = false;
    webView.loadUrl(url);
    ui.postDelayed(() -> {
      if (!walking || token != loadToken || onLoaded == null) return;
      // 45 s and the page never said it had finished. If it is on screen, go on; if not, load again.
      jsWalk(READY_JS, json -> {
        if (token != loadToken || onLoaded == null) return;
        JSONObject o = parseOrEmpty(json);
        if ((o.optBoolean("tabs") || favListLoad) && o.optInt("n") > 150) {
          Runnable r = onLoaded;
          onLoaded = null;
          log("   (the page is on screen, going on)");
          r.run();
        } else {
          loadAttempt(url, token, attempt + 1);
        }
      });
    }, 45000);
  }

  private void jsWalk(String script, Cb cb) {
    if (!walking) return;
    webView.evaluateJavascript(script, v -> {
      if (walking) cb.run(unquote(v));
    });
  }

  // ---- waiting for a page

  /**
   * Waits until the page is really there: the match tabs are on screen and the text has not
   * changed for 2 seconds. Answers the age check YES. ok is false if that did not happen in 20 s.
   */
  private void waitPageReady(final String label, final Flag done) {
    pageReady(0, -1, 0, label, 40, done);
  }

  private void pageReady(final int tries, final int lastHash, final int stable,
              final String label, final int maxTries, final Flag done) {
    if (!walking) return;
    jsWalk(READY_JS, json -> {
      final JSONObject o = parseOrEmpty(json);
      final int h = o.optInt("h");
      final int n = o.optInt("n");
      final boolean tabsShown = o.optBoolean("tabs");
      if (!tabsShown || tries % 8 == 0) {
        // a consent box can cover the page and keep it from loading: answer it
        jsWalk(CONSENT_JS, c -> {
          if ("rejected".equals(c) || "accepted".equals(c)) log("Consent box on screen: " + c);
        });
      }
      if (o.optBoolean("age")) {
        log("Age check on screen: answering YES");
        tryClick("yes", 0, 3, false, res -> {
          ui.postDelayed(() -> pageReady(tries + 1, -1, 0, label, maxTries, done), 800);
        });
        return;
      }
      final int nextStable = (tabsShown && n > 150 && h == lastHash) ? stable + 1 : 0;
      if (nextStable >= 4) {
        if (label != null) status("Page ready ✓ " + label);
        done.run(true);
        return;
      }
      if (tries >= maxTries) {
        done.run(false);
        return;
      }
      ui.postDelayed(() -> pageReady(tries + 1, h, nextStable, label, maxTries, done), 500);
    });
  }

  /**
   * Clicks the tab with this visible text. If it is not on the page yet, tries again
   * once a second, up to maxTries times. Calls done with "ok" or "notfound".
   */
  private void waitClick(final String txt, final int maxTries, final Cb done) {
    tryClick(txt, 0, maxTries, true, done);
  }

  private void tryClick(final String txt, final int tries, final int maxTries,
             final boolean tabOnly, final Cb done) {
    if (!walking) return;
    jsWalk(tabOnly ? clickTab(txt) : clickText(txt), res -> {
      if ("ok".equals(res) || tries + 1 >= maxTries) {
        done.run(res);
      } else {
        ui.postDelayed(() -> tryClick(txt, tries + 1, maxTries, tabOnly, done), 1000);
      }
    });
  }

  /** The tabs in the page's tab row, read once the page is ready. */
  private void readTabRow(final Rec r, final Runnable next) {
    jsWalk(TABS_JS, json -> {
      r.tabRow.clear();
      try {
        JSONArray a = new JSONArray(json);
        for (int i = 0; i < a.length(); i++) r.tabRow.add(a.optString(i));
      } catch (JSONException ignored) {
        // no tab row read: every tab is looked for the long way
      }
      next.run();
    });
  }

  /** How long to look for a tab: long if it is in the tab row, a moment if it is not. */
  private static int findTries(Rec r, String tab) {
    return (r.tabRow.isEmpty() || r.tabRow.contains(tab)) ? 4 : 2;
  }

  // ---- reading a tab after it is clicked

  /**
   * Clicks a tab and waits until its data is really on screen: the page has changed since the
   * click (or the tab shows as selected) and the text has stopped changing for 1.5 s. A tab
   * that shows "no data" is accepted after 4 s. The click is repeated if the tab did not open.
   * Calls done(false, "") when the tab is not on the page.
   */
  private void readTab(final String txt, final int findTries, final int maxTries,
             final boolean requireChange, final TabCb done) {
    jsWalk(SNAP_SEL_JS, json -> {
      final TabPoll p = new TabPoll();
      p.txt = txt;
      p.maxTries = maxTries;
      p.requireChange = requireChange;
      p.before = cleanPage(parseOrEmpty(json).optString("t"), false).hashCode();
      waitClick(txt, findTries, res -> {
        if (!"ok".equals(res)) {
          done.run(false, "");
          return;
        }
        pollTab(p, done);
      });
    });
  }

  private void pollTab(final TabPoll p, final TabCb done) {
    ui.postDelayed(() -> jsWalk(SNAP_SEL_JS, json -> {
      JSONObject o = parseOrEmpty(json);
      String raw = o.optString("t");
      JSONArray sel = o.optJSONArray("s");
      p.tries++;
      String body = cleanPage(raw, false);
      int h = body.hashCode();
      if (h != p.before) p.changed = true;
      boolean selected = false;
      if (sel != null) {
        for (int i = 0; i < sel.length(); i++) {
          if (p.txt.equals(sel.optString(i))) selected = true;
        }
      }
      boolean open = !p.requireChange || p.changed || (selected && p.tries >= 8);
      if (open) {
        if (h == p.lastHash) p.stable++;
        else p.stable = 0;
        p.lastHash = h;
        boolean empty = isEmptyBody(body);
        if (!empty && p.stable >= 3) {
          done.run(true, raw);
          return;
        }
        if (empty && hasNoDataLine(body) && p.stable >= 8) {
          done.run(true, raw);
          return;
        }
      } else if (p.tries % 8 == 0 && p.clicks < 3) {
        p.clicks++;
        log("   the tab did not open, clicking it again");
        jsWalk(clickTab(p.txt), res -> { });
      }
      if (p.tries >= p.maxTries) {
        done.run(true, open ? raw : "");
        return;
      }
      pollTab(p, done);
    }), 500);
  }

  // ---- step 1 and 3: capture one match page

  /**
   * Captures the half data of the page that is loading: SUMMARY and then STATS (1ST HALF, 2ND HALF).
   * The main match gets its SUMMARY and then its LEAGUE TABLE (no stats). Waits for the page before
   * it starts; a page that never shows up is loaded again. On a second pass (r.retry) only what is not captured yet is read again.
   */
  private void captureRecord(final Rec r, final String label, final Runnable done) {
    showPage("Waiting for the page", 0, 1);
    waitPageReady(label, ok -> {
      if (!ok) {
        log("   the page is not ready, loading it again");
        loadThen(r.url, () -> captureRecord(r, label, done));
        return;
      }
      if (r == mainRec) {
        readSummary(r, 0, () -> stepStandings(r, done));
      } else {
        readTabRow(r, () -> readSummary(r, 0, () -> stepStats(r, done)));
      }
    });
  }

  /** SUMMARY: the page as it opens. If it comes back empty the page is still filling: look again. */
  private void readSummary(final Rec r, final int tries, final Runnable next) {
    if (r.retry && "captured".equals(r.state.get("Summary"))) {
      next.run();
      return;
    }
    showPage("Summary", 0, 1);
    jsWalk(SNAP_JS, raw -> {
      boolean empty = isEmptyBody(cleanPage(raw, false));
      if (empty && tries < 20) {
        ui.postDelayed(() -> readSummary(r, tries + 1, next), 500);
        return;
      }
      String header = cleanPage(raw, true);
      r.played = r != mainRec || looksPlayed(header);
      putLeaf(r, r.tabs, "summary", "Summary", trimSummary(header), empty);
      showPage("Summary", 1, 1);
      next.run();
    });
  }

  /**
   * Keeps the match header, the half scores and every goal line of a SUMMARY, and drops the extras
   * that come after them: the preview, referee, venue, capacity, attendance, TV, streaming and the
   * small stats block. (The STATS heading only ends the text after the 1ST HALF block, because the
   * tab row at the top also has a STATS label.)
   */
  static String trimSummary(String text) {
    if (text == null) return "";
    String[] lines = text.split("\n");
    int firstHalf = -1;
    for (int i = 0; i + 1 < lines.length; i++) {
      if (lines[i].trim().equals("1ST HALF") && lines[i + 1].trim().matches("\\d+ - \\d+")) {
        firstHalf = i;
        break;
      }
    }
    int end = lines.length;
    for (int i = 0; i < lines.length; i++) {
      String up = lines[i].trim().toUpperCase(Locale.ROOT);
      boolean stop = up.equals("FLASHSCORE PREVIEW") || up.equals("MATCH INFORMATION")
          || up.equals("TV CHANNEL") || up.equals("LIVE STREAMING")
          || up.startsWith("REFEREE:") || up.startsWith("VENUE:")
          || (firstHalf >= 0 && i > firstHalf && up.equals("STATS"));
      if (stop) {
        end = i;
        break;
      }
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < end; i++) sb.append(lines[i]).append('\n');
    return sb.toString().trim();
  }

  /** STATS: the 1ST HALF and the 2ND HALF views. The MATCH view only opens first; it is not kept. */
  private void stepStats(final Rec r, final Runnable next) {
    if (stepDone(r, "Stats")) {
      next.run();
      return;
    }
    showPage("Stats", 0, 2);
    readTab("stats", findTries(r, "stats"), 40, true, (found, raw) -> {
      if (!found) {
        putMissing(r, r.tabs, "stats", "Stats");
        next.run();
        return;
      }
      final JSONObject stats = objectFor(r, r.tabs, "stats", "Stats");
      // no data on the MATCH view: the half tabs are not there either, so do not wait for them
      final boolean quick = isEmptyBody(cleanPage(raw, false));
      statSub(r, stats, "1st half", "first_half", "Stats / 1st half", 1, quick,
          () -> statSub(r, stats, "2nd half", "second_half", "Stats / 2nd half", 2, quick, next));
    });
  }

  private void statSub(final Rec r, final JSONObject parent, final String clickLabel,
             final String key, final String name, final int step,
             final boolean quick, final Runnable next) {
    readTab(clickLabel, quick ? 1 : 4, 40, true, (found, raw) -> {
      if (!found) {
        putMissing(r, parent, key, name);
      } else {
        putBody(r, parent, key, name, raw);
      }
      showPage("Stats", step, 2);
      next.run();
    });
  }

  // ---- the league table of the main match

  /**
   * LEAGUE TABLE (main match only): the STANDINGS tab, then its Overall, Home and Away views.
   * Each view is read as rows once they are on screen and have stopped changing. Home and Away
   * must differ from the view read before them (the table was really swapped) unless 8 s pass.
   * No STANDINGS tab = "missing" (not a failure). A view that never shows rows = "empty"; when
   * Overall is empty, Home and Away are marked the same way without waiting for them.
   */
  private void stepStandings(final Rec r, final Runnable next) {
    if (stepDone(r, "Standings")) {
      next.run();
      return;
    }
    status("Reading the league table...");
    showPage("League table", 0, STAND_VIEWS.length);
    readTabRow(r, () -> waitClick("standings", findTries(r, "standings"), res -> {
      if (!"ok".equals(res)) {
        putMissing(r, r.tabs, "standings", "Standings");
        log("   no STANDINGS tab on this match page");
        showPage("League table", STAND_VIEWS.length, STAND_VIEWS.length);
        next.run();
        return;
      }
      standView(r, objectFor(r, r.tabs, "standings", "Standings"), 0, next);
    }));
  }

  /** Reads view number i of the league table, then the next one. */
  private void standView(final Rec r, final JSONObject st, final int i, final Runnable next) {
    if (!walking) return;
    if (i >= STAND_VIEWS.length) {
      next.run();
      return;
    }
    final String view = STAND_VIEWS[i];
    final String name = "Standings / " + cap(view);
    showPage("League table", i, STAND_VIEWS.length);
    if (r.retry && "captured".equals(r.state.get(name))) {
      standView(r, st, i + 1, next);   // captured on an earlier pass
      return;
    }
    final StandPoll p = new StandPoll();
    p.view = view;
    JSONObject before = i > 0 ? st.optJSONObject(STAND_VIEWS[i - 1]) : null;
    p.prevSig = before == null ? "" : before.optString("text");
    if (i == 0) {
      pollStand(r, st, i, p, next);   // Overall is the view the STANDINGS tab opens on
      return;
    }
    p.clicks = 1;
    waitClick(view, 3, res -> {
      if (!"ok".equals(res)) {
        putMissing(r, st, view, name);
        log("   no " + cap(view) + " view in the league table");
        standView(r, st, i + 1, next);
        return;
      }
      pollStand(r, st, i, p, next);
    });
  }

  /**
   * Waits for the view's rows: the view must show as selected, its rows must have stopped changing
   * (1.5 s) and, for Home and Away, differ from the view before. A click that did not open the view
   * is repeated (twice at most). After 20 s the view is recorded as it is (rows) or as empty.
   */
  private void pollStand(final Rec r, final JSONObject st, final int i, final StandPoll p,
             final Runnable next) {
    ui.postDelayed(() -> jsWalk(STANDINGS_JS, json -> {
      JSONObject o = parseOrEmpty(json);
      p.tries++;
      int rows = o.optInt("rows");
      JSONObject view = o.optJSONObject("view");
      // on the STANDINGS page (its tab shows as selected) and on the wanted view
      boolean onPage = hasText(o.optJSONArray("sel"), "standings");
      boolean selected = onPage && (hasText(o.optJSONArray("sel"), p.view)
          || ("overall".equals(p.view) && !hasText(o.optJSONArray("tabs"), "overall")));
      String sig = view == null ? "" : view.optString("text");
      if (rows > 0 && selected) {
        int h = sig.hashCode();
        p.stable = (h == p.lastHash) ? p.stable + 1 : 0;
        p.lastHash = h;
        boolean fresh = p.prevSig.isEmpty() || !sig.equals(p.prevSig);
        if (p.stable >= 3 && (fresh || p.tries >= 16)) {
          standDone(r, st, i, o, false, next);
          return;
        }
      } else {
        p.stable = 0;
        p.lastHash = -1;
        if (rows == 0 && onPage && o.optBoolean("nd") && p.tries >= 10) {
          standDone(r, st, i, null, true, next);
          return;
        }
        if (!selected && p.tries % 8 == 0 && p.clicks < 3) {
          p.clicks++;
          log("   the " + cap(p.view) + " view did not open, clicking it again");
          jsWalk(clickTab(p.view), res -> { });
        }
      }
      if (p.tries >= 40) {
        standDone(r, st, i, (rows > 0 && selected) ? o : null, false, next);
        return;
      }
      pollStand(r, st, i, p, next);
    }), 500);
  }

  /** Records view number i (o is the page's answer, or null when there is nothing) and goes on. */
  private void standDone(final Rec r, final JSONObject st, final int i, final JSONObject o,
             final boolean nodata, final Runnable next) {
    String key = STAND_VIEWS[i];
    JSONObject view = o == null ? null : o.optJSONObject("view");
    putStanding(r, st, key, "Standings / " + cap(key), view, nodata);
    if (view != null) {
      if (!st.has("competition") && !o.optString("competition").isEmpty()) {
        jput(st, "competition", o.optString("competition"));
      }
      log("   league table / " + cap(key) + ": " + o.optInt("rows") + " rows");
    } else {
      log("   league table / " + cap(key) + ": "
          + (nodata ? "the page says there is no table" : "no rows came"));
    }
    int nextI = i + 1;
    if (view == null && i == 0) {
      // no Overall table: Home and Away are marked the same way, without waiting for them
      for (int j = 1; j < STAND_VIEWS.length; j++) {
        putStanding(r, st, STAND_VIEWS[j], "Standings / " + cap(STAND_VIEWS[j]), null, nodata);
      }
      nextI = STAND_VIEWS.length;
    }
    showPage("League table", Math.min(nextI, STAND_VIEWS.length), STAND_VIEWS.length);
    standView(r, st, nextI, next);
  }

  /** Records one view. Rows an earlier pass captured are never replaced by an empty view. */
  private void putStanding(Rec r, JSONObject parent, String key, String name, JSONObject view,
               boolean nodata) {
    if (view != null) {
      jput(view, "status", "captured");
      jput(parent, key, view);
      r.state.put(name, "captured");
      return;
    }
    if ("captured".equals(r.state.get(name))) return;
    r.state.put(name, nodata ? "nodata" : "empty");
    jput(parent, key, leaf("empty", ""));
  }

  /** How many views of the league table were captured. */
  private static int standingsCount(Rec r) {
    int n = 0;
    if (r == null) return 0;
    for (Map.Entry<String, String> e : r.state.entrySet()) {
      if (e.getKey().startsWith("Standings / ") && "captured".equals(e.getValue())) n++;
    }
    return n;
  }

  /** On a second pass: true when this tab (and its sub-tabs) was captured on an earlier pass. */
  private static boolean stepDone(Rec r, String prefix) {
    if (!r.retry) return false;
    boolean any = false;
    for (Map.Entry<String, String> e : r.state.entrySet()) {
      String k = e.getKey();
      if (k.equals(prefix) || k.startsWith(prefix + " / ")) {
        any = true;
        if (!"captured".equals(e.getValue()) && !"nodata".equals(e.getValue())) return false;
      }
    }
    return any;
  }

  /** The object a tab with sub-tabs is kept in. An object from an earlier pass is reused. */
  private JSONObject objectFor(Rec r, JSONObject parent, String key, String name) {
    JSONObject cur = parent.optJSONObject(key);
    if (cur != null && !cur.has("status")) return cur;
    JSONObject fresh = new JSONObject();
    jput(parent, key, fresh);
    r.state.remove(name);
    return fresh;
  }

  private void finishRecord(Rec r) {
    r.done = true;
    rebuildLists(r);
    // A match that has not been played has no stats, so empty tabs are expected there.
    r.complete = r.summaryOk && (!r.emptyFound || !r.played);
    log((r == mainRec ? "Main match" : "Match") + ": " + (r.complete ? "complete" : "incomplete")
        + (r.played ? "" : "  (not played yet, so empty tabs are normal)")
        + (r.missing.isEmpty() ? "" : "  (not on page: " + join(r.missing) + ")")
        + (r.emptyTabs.isEmpty() ? "" : "  (empty: " + join(r.emptyTabs) + ")"));
    if (r != mainRec && !r.counted) {
      r.counted = true;
      doneSlots += r.groups.size();
      updateCounter();
    }
  }

  /** Rebuilds the missing / empty lists from what each tab ended up as. */
  private static void rebuildLists(Rec r) {
    r.missing.clear();
    r.emptyTabs.clear();
    boolean failed = false;
    for (Map.Entry<String, String> e : r.state.entrySet()) {
      String v = e.getValue();
      if ("missing".equals(v)) {
        r.missing.add(e.getKey());
      } else if ("empty".equals(v)) {
        r.emptyTabs.add(e.getKey());
        failed = true;
      } else if ("nodata".equals(v)) {
        r.emptyTabs.add(e.getKey());   // the page itself says there is no data: not a failure
      }
    }
    r.emptyFound = failed;
    r.summaryOk = "captured".equals(r.state.get("Summary"));
  }

  private static boolean looksPlayed(String header) {
    String u = header.toUpperCase(Locale.ROOT);
    return u.contains("FINISHED") || u.contains("AFTER EXTRA TIME") || u.contains("AFTER PENALTIES")
        || u.contains("AWARDED") || u.contains("WALKOVER");
  }

  // ---- step 1: the main match, then the H2H tab

  private void walkMain() {
    setLabel("Main match");
    captureRecord(mainRec, "main match", () -> {
      finishRecord(mainRec);
      stepH2H(0);
    });
  }

  private void stepH2H(final int attempt) {
    status("Opening the H2H tab...");
    setLabel("Main match");
    showPage("H2H", 0, 1);
    h2hDirectTried = false;
    waitClick("h2h", 20, res -> {
      if (!"ok".equals(res)) {
        if (attempt < 2) {
          status("H2H tab not found. Loading the main page again...");
          loadThen(matchUrl, () -> waitPageReady("main match", ok -> stepH2H(attempt + 1)));
          return;
        }
        status("H2H tab not found. Only the main match was saved.");
        pageNotes.add("H2H tab not found on the main match page.");
        finishWalk(true);
        return;
      }
      waitPageReady(null, ok -> waitClick("overall", 3, o ->
          waitPageReady(null, ok2 -> pollH2H(0, attempt))));
    });
  }

  /**
   * Waits for the H2H sections to render (up to 35 s). If they are not there after 12 s the tab
   * is clicked again; after 20 s the H2H page is opened by its address instead of the tab; and if
   * they still do not show, the main page is loaded again (twice at most).
   */
  private void pollH2H(final int tries, final int attempt) {
    if (!walking) return;
    jsWalk(H2H_LIST_JS, json -> {
      JSONObject o = parseOrEmpty(json);
      JSONArray secs = o.optJSONArray("sections");
      int lastCount = 0;
      boolean h2h = false;
      if (secs != null) {
        for (int i = 0; i < secs.length(); i++) {
          JSONObject s = secs.optJSONObject(i);
          if (s == null) continue;
          String type = s.optString("type");
          if ("h2h".equals(type)) h2h = true;
          if ("last".equals(type)) lastCount++;
        }
      }
      if (h2h && lastCount >= 2) {
        showMore(o, 0);
        return;
      }
      if (tries == 12) {
        log("   the H2H lists are not there yet, opening the tab again");
        jsWalk(clickTab("h2h"), res -> { });
      }
      if (tries == 20 && !h2hDirectTried) {
        h2hDirectTried = true;
        log("   the H2H lists are still not there, opening the H2H page by its address");
        status("Opening the H2H page directly...");
        jsWalk(H2H_HREF_JS, href -> {
          String url = href.startsWith("http") ? href : h2hUrlFor(matchUrl);
          loadThen(url, () -> waitPageReady(null, ok -> pollH2H(0, attempt)));
        });
        return;
      }
      if (tries < 35) {
        ui.postDelayed(() -> pollH2H(tries + 1, attempt), 1000);
        return;
      }
      if (attempt < 2) {
        status("H2H did not load. Loading the main page again...");
        loadThen(matchUrl, () -> waitPageReady("main match", ok -> stepH2H(attempt + 1)));
        return;
      }
      pageNotes.add("The H2H lists did not load.");
      showMore(o, 0);
    });
  }

  private static final Pattern MATCH_BASE =
      Pattern.compile("^(https?://[^/?#]+/match/[^/?#]+/[^/?#]+/[^/?#]+)[^?#]*(\\?[^#]*)?");

  /**
   * A pasted link can be a tab of the match (H2H, odds, standings). The walk starts from the
   * match page itself: .../team-a/team-b/h2h/overall/?mid=X becomes .../team-a/team-b/?mid=X.
   * Any other kind of link is left as it is.
   */
  private static String baseMatchUrl(String url) {
    Matcher m = MATCH_BASE.matcher(url);
    if (!m.find()) return url;
    return m.group(1) + "/" + (m.group(2) == null ? "" : m.group(2));
  }

  /** The H2H page of a match: .../match/.../?mid=X becomes .../match/.../h2h/overall/?mid=X. */
  private static String h2hUrlFor(String url) {
    int q = url.indexOf('?');
    String path = q < 0 ? url : url.substring(0, q);
    String query = q < 0 ? "" : url.substring(q);
    if (path.contains("/h2h/")) return url;
    if (!path.endsWith("/")) path += "/";
    return path + "h2h/overall/" + query;
  }

  /**
   * Clicks "Show more matches" every time, at least once, and again while a team still has
   * fewer than LAST_COUNT league matches (or H2H fewer than H2H_COUNT) to take.
   */
  private void showMore(final JSONObject o, final int round) {
    if (!walking) return;
    if ((round > 0 && !isShort(o)) || round >= MAX_MORE_ROUNDS) {
      processSections(o);
      return;
    }
    final int before = rowTotal(o);
    showPage("Show more matches", round, MAX_MORE_ROUNDS);
    jsWalk(SHOW_MORE_JS, n -> {
      int clicked = 0;
      try {
        clicked = Integer.parseInt(n.trim());
      } catch (NumberFormatException ignored) {
        // treated as no button
      }
      if (clicked == 0) {
        log(round == 0 ? "No 'Show more matches' button on the page."
            : "No more 'Show more matches' buttons.");
        processSections(o);
        return;
      }
      log("Show more matches: clicked " + clicked + " button(s) (round " + (round + 1) + ").");
      waitRowsGrow(before, 0, -1, 0, (grown, grew) -> {
        if (grew) {
          showMore(grown, round + 1);
        } else {
          processSections(grown);
        }
      });
    });
  }

  /** After a click: waits until the lists have more rows and have stopped growing. */
  private void waitRowsGrow(final int before, final int tries, final int lastTotal,
               final int stable, final Grown done) {
    ui.postDelayed(() -> jsWalk(H2H_LIST_JS, json -> {
      JSONObject o = parseOrEmpty(json);
      int total = rowTotal(o);
      int st = (total == lastTotal) ? stable + 1 : 0;
      if (total > before && st >= 2) {
        done.run(o, true);
        return;
      }
      if (tries >= 14) {
        done.run(o, total > before);
        return;
      }
      waitRowsGrow(before, tries + 1, total, st, done);
    }), 700);
  }

  private static int rowTotal(JSONObject o) {
    int n = 0;
    JSONArray secs = o.optJSONArray("sections");
    if (secs == null) return 0;
    for (int i = 0; i < secs.length(); i++) {
      JSONObject s = secs.optJSONObject(i);
      JSONArray rows = s == null ? null : s.optJSONArray("rows");
      if (rows != null) n += rows.length();
    }
    return n;
  }

  /** What would be taken from the lists as they are now. */
  private static class Plan {
    JSONObject h2hSec;
    JSONObject homeSec;
    JSONObject awaySec;
    List<JSONObject> h2h = new ArrayList<>();
    List<JSONObject> home = new ArrayList<>();
    List<JSONObject> away = new ArrayList<>();
    String homeLeague = "";
    String awayLeague = "";
    int homeSkipped;
    int awaySkipped;
  }

  private Plan plan(JSONObject o) {
    Plan p = new Plan();
    JSONArray secs = o.optJSONArray("sections");
    List<JSONObject> lastSecs = new ArrayList<>();
    if (secs != null) {
      for (int i = 0; i < secs.length(); i++) {
        JSONObject s = secs.optJSONObject(i);
        if (s == null) continue;
        String type = s.optString("type");
        if ("h2h".equals(type) && p.h2hSec == null) {
          p.h2hSec = s;
        } else if ("last".equals(type)) {
          lastSecs.add(s);
        }
      }
    }
    p.homeSec = lastSecs.size() >= 1 ? lastSecs.get(0) : null;
    p.awaySec = lastSecs.size() >= 2 ? lastSecs.get(1) : null;
    int[] skipped = new int[1];
    p.h2h = pick(p.h2hSec, H2H_COUNT, "", skipped);
    p.homeLeague = leagueCode(p.homeSec);
    p.home = pick(p.homeSec, LAST_COUNT, p.homeLeague, skipped);
    p.homeSkipped = skipped[0];
    p.awayLeague = leagueCode(p.awaySec);
    p.away = pick(p.awaySec, LAST_COUNT, p.awayLeague, skipped);
    p.awaySkipped = skipped[0];
    return p;
  }

  private boolean isShort(JSONObject o) {
    Plan p = plan(o);
    return (p.h2hSec != null && p.h2h.size() < H2H_COUNT)
        || (p.homeSec != null && p.home.size() < LAST_COUNT)
        || (p.awaySec != null && p.away.size() < LAST_COUNT);
  }

  /**
   * The competition code of a row: "27.09.26 L2 Alianza Huanuco Tacna Heroica 2 2" gives "L2".
   * Empty when the row does not look like that.
   */
  private static String codeOf(String rowText) {
    Matcher m = ROW_CODE.matcher(rowText == null ? "" : rowText.trim());
    return m.find() ? m.group(1) : "";
  }

  /** True for a row that can be taken: it has a match link and is not the main match. */
  private boolean usable(JSONObject row) {
    if (row == null) return false;
    String id = midOf(row.optString("h"));
    return !row.optString("h").isEmpty() && !id.isEmpty() && !id.equals(mid);
  }

  /**
   * The league of a team's list: the competition code that most of its latest matches carry.
   * Friendlies, cups and European games are a few rows each, so the league wins. On a tie a
   * code that is not a known friendly/cup/European code wins, then the more recent match. Empty
   * when no code can be read (then nothing is filtered).
   */
  private String leagueCode(JSONObject sec) {
    if (sec == null) return "";
    JSONArray rows = sec.optJSONArray("rows");
    if (rows == null) return "";
    Map<String, Integer> count = new LinkedHashMap<>();
    Set<String> seen = new HashSet<>();
    int looked = 0;
    for (int i = 0; i < rows.length() && looked < LEAGUE_WINDOW; i++) {
      JSONObject row = rows.optJSONObject(i);
      if (!usable(row)) continue;
      if (!seen.add(midOf(row.optString("h")))) continue;
      looked++;
      String code = codeOf(row.optString("t"));
      if (code.isEmpty()) continue;
      Integer c = count.get(code);
      count.put(code, c == null ? 1 : c + 1);
    }
    String best = "";
    int bestN = 0;
    for (Map.Entry<String, Integer> e : count.entrySet()) {
      boolean better = e.getValue() > bestN
          || (e.getValue() == bestN && NOT_LEAGUE.contains(best) && !NOT_LEAGUE.contains(e.getKey()));
      if (better) {
        best = e.getKey();
        bestN = e.getValue();
      }
    }
    return best;
  }

  /**
   * The first max matches of a section, newest first, without the main match, without repeats
   * and, when a league code is given, only matches of that competition. skipped[0] is the
   * number of matches left out because they were another competition.
   */
  private List<JSONObject> pick(JSONObject sec, int max, String league, int[] skipped) {
    List<JSONObject> out = new ArrayList<>();
    skipped[0] = 0;
    if (sec == null) return out;
    JSONArray rows = sec.optJSONArray("rows");
    if (rows == null) return out;
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < rows.length() && out.size() < max; i++) {
      JSONObject row = rows.optJSONObject(i);
      if (!usable(row)) continue;
      if (!seen.add(midOf(row.optString("h")))) continue;
      if (!league.isEmpty() && !league.equals(codeOf(row.optString("t")))) {
        skipped[0]++;
        continue;
      }
      out.add(row);
    }
    return out;
  }

  private static final Pattern MATCH_PATH = Pattern.compile("/match/[^/?#]+/[^/?#]+/[^/?#]+");

  /** ".../match/football/team-a-ID/team-b-ID" of a match address, without host, tab or query. */
  private static String matchPathOf(String url) {
    Matcher m = MATCH_PATH.matcher(url == null ? "" : url);
    return m.find() ? m.group() : "";
  }

  /**
   * The pasted link had no ?mid=. A match that has been played is in the lists with its mid:
   * the row whose match address is the main match's and whose date is the main match's date
   * ("23.10.26"). Sets mid (and the main record) when it finds it. If it does not, the mid stays
   * empty: a match not played yet is not in the lists, so there is nothing to leave out.
   */
  private void takeMidFrom(JSONObject o, String date) {
    String path = matchPathOf(matchUrl);
    JSONArray secs = o.optJSONArray("sections");
    String found = "";
    if (!path.isEmpty() && !date.isEmpty() && secs != null) {
      for (int i = 0; i < secs.length() && found.isEmpty(); i++) {
        JSONObject s = secs.optJSONObject(i);
        JSONArray rows = s == null ? null : s.optJSONArray("rows");
        if (rows == null) continue;
        for (int j = 0; j < rows.length(); j++) {
          JSONObject row = rows.optJSONObject(j);
          if (row == null) continue;
          String href = row.optString("h");
          String id = midOf(href);
          if (!id.isEmpty() && path.equalsIgnoreCase(matchPathOf(href))
              && row.optString("t").contains(date)) {
            found = id;
            break;
          }
        }
      }
    }
    if (found.isEmpty()) {
      log("The link had no ?mid= and the main match is not in the lists. Its mid stays empty.");
      pageNotes.add("The link had no ?mid= and the main match was not found in the lists, "
          + "so its mid is empty.");
      return;
    }
    mid = found;
    matchUrl = matchUrl + (matchUrl.contains("?") ? "&" : "?") + "mid=" + mid;
    if (mainRec != null) {
      mainRec.mid = mid;
      mainRec.url = matchUrl;
    }
    log("The link had no ?mid=. The main match is in the lists: " + mid);
  }

  /** Builds the list of matches to open from what is on the page now. */
  private void processSections(JSONObject o) {
    if (!walking) return;
    if (!midChecked) {
      midChecked = true;
      jsWalk(PAGE_DATE_JS, date -> {
        takeMidFrom(o, date.trim());
        processSections(o);
      });
      return;
    }
    Plan p = plan(o);
    Map<String, Rec> byMid = new LinkedHashMap<>();
    List<Rec> h2hSel = select(p.h2h, "h2h", byMid);
    List<Rec> homeSel = select(p.home, "home", byMid);
    List<Rec> awaySel = select(p.away, "away", byMid);

    if (p.homeSec != null) {
      String n = p.homeSec.optString("name").trim();
      homeName = n.isEmpty() ? "Home" : n;
    }
    if (p.awaySec != null) {
      String n = p.awaySec.optString("name").trim();
      awayName = n.isEmpty() ? "Away" : n;
    }
    homeLeague = p.homeLeague;
    awayLeague = p.awayLeague;
    if (p.homeSec != null) {
      log(homeName + ": league " + (homeLeague.isEmpty() ? "not known (no filter)" : homeLeague)
          + ", " + p.homeSkipped + " other-competition match(es) left out.");
    }
    if (p.awaySec != null) {
      log(awayName + ": league " + (awayLeague.isEmpty() ? "not known (no filter)" : awayLeague)
          + ", " + p.awaySkipped + " other-competition match(es) left out.");
    }
    if (p.h2hSec == null) pageNotes.add("HEAD-TO-HEAD MATCHES section not found.");
    if (p.homeSec == null) pageNotes.add("LAST MATCHES section for the home team not found.");
    if (p.awaySec == null) pageNotes.add("LAST MATCHES section for the away team not found.");
    if (p.h2hSec != null && h2hSel.size() < H2H_COUNT) {
      pageNotes.add("Only " + h2hSel.size() + " of " + H2H_COUNT + " head-to-head matches on the page.");
    }
    if (p.homeSec != null && homeSel.size() < LAST_COUNT) {
      pageNotes.add("Only " + homeSel.size() + " of " + LAST_COUNT + " league matches for " + homeName + ".");
    }
    if (p.awaySec != null && awaySel.size() < LAST_COUNT) {
      pageNotes.add("Only " + awaySel.size() + " of " + LAST_COUNT + " league matches for " + awayName + ".");
    }

    recs.clear();
    recs.addAll(byMid.values());
    h2hSlots.clear();
    h2hSlots.addAll(h2hSel);
    homeSlots.clear();
    homeSlots.addAll(homeSel);
    awaySlots.clear();
    awaySlots.addAll(awaySel);
    totalSlots = h2hSel.size() + homeSel.size() + awaySel.size();
    doneSlots = 0;
    updateCounter();
    status("Found " + totalSlots + " matches to scrap (" + recs.size() + " pages to open): "
        + homeSel.size() + " " + homeName + ", " + awaySel.size() + " " + awayName
        + ", " + h2hSel.size() + " H2H.");
    if (recs.isEmpty()) {
      finishWalk(true);
      return;
    }
    nextRec(0);
  }

  /** One Rec per distinct match; a match in more than one list is the same Rec in each. */
  private List<Rec> select(List<JSONObject> rows, String group, Map<String, Rec> byMid) {
    List<Rec> out = new ArrayList<>();
    for (JSONObject row : rows) {
      String href = row.optString("h");
      String id = midOf(href);
      Rec r = byMid.get(id);
      if (r == null) {
        r = new Rec();
        r.mid = id;
        r.url = href;
        r.rowText = row.optString("t");
        byMid.put(id, r);
      }
      r.groups.add(group);
      out.add(r);
    }
    return out;
  }

  /** Opens the next match from the H2H tab and captures it. */
  private void nextRec(final int i) {
    if (!walking) return;
    if (i >= recs.size()) {
      startRetry();
      return;
    }
    final Rec r = recs.get(i);
    setLabel(groupLabel(r) + "  ·  " + shorten(r.rowText));
    showPage("Opening the page", 0, 1);
    status("Opening match " + (i + 1) + " of " + recs.size() + ": " + shorten(r.rowText));
    loadThen(r.url, () -> captureRecord(r, shorten(r.rowText), () -> {
      finishRecord(r);
      nextRec(i + 1);
    }));
  }

  // ---- going back for what is missing

  /**
   * True for a played match whose summary is not captured, that has a tab that came back empty,
   * or whose 1st half or 2nd half tab was not found on the page.
   */
  private static boolean needsRetry(Rec r) {
    return r != null && r.played && (!r.done || !r.summaryOk || r.emptyFound
        || "missing".equals(r.state.get("Stats / 1st half"))
        || "missing".equals(r.state.get("Stats / 2nd half")));
  }

  private static int capturedIn(Rec r) {
    int n = 0;
    if (r == null) return 0;
    for (String v : r.state.values()) {
      if ("captured".equals(v)) n++;
    }
    return n;
  }

  private int capturedCount() {
    int n = capturedIn(mainRec);
    for (Rec r : recs) n += capturedIn(r);
    return n;
  }

  /**
   * After every match has been opened once: goes back to the ones with a tab that came back
   * empty (or a summary that did not load) and reads only what is still missing. Stops when
   * nothing is left, when a pass brought nothing new, or after MAX_RETRY_PASSES passes.
   */
  private void startRetry() {
    if (!walking) return;
    final List<Rec> todo = new ArrayList<>();
    if (needsRetry(mainRec)) todo.add(mainRec);
    for (Rec r : recs) {
      if (needsRetry(r)) todo.add(r);
    }
    int now = capturedCount();
    if (todo.isEmpty()) {
      finishWalk(true);
      return;
    }
    if (retryPass >= MAX_RETRY_PASSES || (capturedBefore >= 0 && now <= capturedBefore)) {
      log(todo.size() + " page(s) still have an empty or missing tab after " + retryPass
          + " extra pass(es). Saving what was collected.");
      finishWalk(true);
      return;
    }
    capturedBefore = now;
    retryPass++;
    status("Going back to " + todo.size() + " page(s) with empty or missing tabs (extra pass " + retryPass + ").");
    retryRec(todo, 0);
  }

  private void retryRec(final List<Rec> todo, final int i) {
    if (!walking) return;
    if (i >= todo.size()) {
      startRetry();
      return;
    }
    final Rec r = todo.get(i);
    r.retry = true;
    r.passes++;
    final String name = r == mainRec ? "main match" : shorten(r.rowText);
    setLabel("Going back  ·  " + name);
    showPage("Opening the page", 0, 1);
    status("Going back to " + name + " (" + (i + 1) + " of " + todo.size() + ", extra pass " + retryPass + ")");
    loadThen(r.url, () -> captureRecord(r, name, () -> {
      finishRecord(r);
      retryRec(todo, i + 1);
    }));
  }


  private String groupLabel(Rec r) {
    List<String> names = new ArrayList<>();
    for (String g : r.groups) {
      if ("home".equals(g)) names.add(homeName);
      else if ("away".equals(g)) names.add(awayName);
      else names.add("H2H");
    }
    return join(names, " + ");
  }

  // ---- finishing

  /** The result of the match that was just walked, as one JSON object (same layout as always). */
  private JSONObject buildResultJson() {
    int home = countComplete(homeSlots);
    int away = countComplete(awaySlots);
    int h2h = countComplete(h2hSlots);
    int overall = home + away + h2h;

    JSONObject out = new JSONObject();
    jput(out, "mid", mid);
    jput(out, "match_url", matchUrl);

    JSONObject mainObj = new JSONObject();
    jput(mainObj, "complete", mainRec.complete);
    jput(mainObj, "played", mainRec.played);
    jput(mainObj, "tabs", mainRec.tabs);
    jput(mainObj, "not_on_page", toArray(mainRec.missing));
    jput(mainObj, "empty", toArray(mainRec.emptyTabs));
    jput(out, "main_match", mainObj);

    JSONArray h2hArr = new JSONArray();
    for (Rec r : h2hSlots) h2hArr.put(recJson(r));
    JSONArray homeArr = new JSONArray();
    for (Rec r : homeSlots) homeArr.put(recJson(r));
    JSONArray awayArr = new JSONArray();
    for (Rec r : awaySlots) awayArr.put(recJson(r));
    jput(out, "h2h", h2hArr);

    JSONObject homeObj = new JSONObject();
    jput(homeObj, "name", homeName);
    jput(homeObj, "league_code", homeLeague);
    jput(homeObj, "matches", homeArr);
    JSONObject awayObj = new JSONObject();
    jput(awayObj, "name", awayName);
    jput(awayObj, "league_code", awayLeague);
    jput(awayObj, "matches", awayArr);
    JSONObject last = new JSONObject();
    jput(last, "home_team", homeObj);
    jput(last, "away_team", awayObj);
    jput(out, "last_matches", last);

    JSONObject marks = new JSONObject();
    jput(marks, "overall", overall);
    jput(marks, "overall_of", TARGET_TOTAL);
    jput(marks, "home", home);
    jput(marks, "home_of", LAST_COUNT);
    jput(marks, "away", away);
    jput(marks, "away_of", LAST_COUNT);
    jput(marks, "h2h", h2h);
    jput(marks, "h2h_of", H2H_COUNT);
    jput(marks, "main_match_complete", mainRec.complete);
    jput(marks, "standings", standingsCount(mainRec));
    jput(marks, "standings_of", STAND_VIEWS.length);
    jput(out, "marks", marks);

    jput(out, "unavailable", unavailableJson());
    jput(out, "notes", toArray(pageNotes));
    jput(out, "complete_count", overall);
    jput(out, "total_count", totalSlots);
    jput(out, "extra_passes", retryPass);
    jput(out, "collected_at", System.currentTimeMillis());
    return out;
  }

  /** Stops the walk, saves whatever was collected, shows the marks and, if asked, notifies. */
  private void finishWalk(boolean notify) {
    if (!walking) return;
    if (favMode) {
      favMatchDone(notify);
      return;
    }
    walking = false;
    onLoaded = null;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    refreshScrapLabel();
    progressPanel.setVisibility(View.GONE);
    if (mainRec == null) return;

    int home = countComplete(homeSlots);
    int away = countComplete(awaySlots);
    int h2h = countComplete(h2hSlots);
    int overall = home + away + h2h;

    JSONObject out = buildResultJson();
    String unavailable = unavailableText();

    String json;
    try {
      json = out.toString(1);
    } catch (JSONException e) {
      json = out.toString();
    }
    lastJson = json;
    lastName = "flashscore_" + mid + "_" + (System.currentTimeMillis() / 1000) + ".json";
    lastSavedUri = null;
    saveToDownloads(lastName, json);
    badge.setVisibility(View.VISIBLE);

    StringBuilder m = new StringBuilder();
    m.append(markLine("Overall", overall, TARGET_TOTAL)).append('\n');
    m.append(markLine(shorten(homeName, 9), home, LAST_COUNT)).append('\n');
    m.append(markLine(shorten(awayName, 9), away, LAST_COUNT)).append('\n');
    m.append(markLine("H2H", h2h, H2H_COUNT)).append('\n');
    if ("missing".equals(mainRec.state.get("Standings"))) {
      m.append(String.format(Locale.US, "%-9s not on the page", "Table")).append('\n');
    } else {
      m.append(markLine("Table", standingsCount(mainRec), STAND_VIEWS.length)).append('\n');
    }
    m.append("Main match  ").append(mainRec.complete ? "complete ✓" : "incomplete !");
    marksView.setText(m.toString());
    unavailView.setText(unavailable.isEmpty()
        ? "Unavailable tabs: none"
        : "Unavailable tabs\n" + unavailable);
    resultPanel.setVisibility(View.VISIBLE);

    String summary = overall + " of " + TARGET_TOTAL + " matches complete";
    status("Done: " + summary + ". Main match "
        + (mainRec.complete ? "complete" : "incomplete") + "."
        + (lastSavedUri != null ? " Saved to Downloads: " + lastName : ""));
    if (notify) {
      notifyDone("Scrap finished", summary + ". Tap to open Downloads.");
    }
  }


  // ---------------------------------------------------------------- favorites mode

  private void resetFav() {
    favQueue.clear();
    favIndex = 0;
    favResults = new JSONArray();
    favLines.clear();
    favNotes.clear();
    favUnavail.setLength(0);
    favCompleteCount = 0;
  }

  /** Scrap all (no link): open the favorites page, read its matches, walk them one by one. */
  private void startFavorites() {
    openToken++;
    awaitingReady = false;
    openingFav = false;
    resetData();
    resetFav();
    favMode = true;
    favStop = false;
    favListLoad = true;
    resetLogin();
    badge.setVisibility(View.GONE);
    resetPanels();

    walking = true;
    scrapBtn.setText("Stop");
    showBrowser();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    matchLabel.setText("Favorites");
    showPage("Opening your favorites", 0, 1);
    status("Scrap started on your Flashscore favorites. Keep the app open until it says done.");
    loadThen(FAV_URL, () -> favReady(0, -1, 0));
  }

  /** Waits for the favorites page to settle (answers the consent box and the age check). */
  private void favReady(final int tries, final int lastHash, final int stable) {
    if (!walking) return;
    jsWalk(READY_JS, json -> {
      final JSONObject o = parseOrEmpty(json);
      final int h = o.optInt("h");
      final int n = o.optInt("n");
      if (tries % 6 == 0) {
        jsWalk(CONSENT_JS, c -> {
          if ("rejected".equals(c) || "accepted".equals(c)) log("Consent box on screen: " + c);
        });
      }
      if (o.optBoolean("age")) {
        log("Age check on screen: answering YES");
        tryClick("yes", 0, 3, false, res ->
            ui.postDelayed(() -> favReady(tries + 1, -1, 0), 800));
        return;
      }
      final int nextStable = (n > 150 && h == lastHash) ? stable + 1 : 0;
      if (nextStable >= 4 || tries >= 60) {
        showPage("Reading the favorites list", 0, 1);
        favScroll(0, -1, 0);
        return;
      }
      ui.postDelayed(() -> favReady(tries + 1, h, nextStable), 500);
    });
  }

  /** Scrolls down and reads the rows until their number stops growing. */
  private void favScroll(final int tries, final int lastCount, final int stable) {
    if (!walking) return;
    jsWalk(FAV_SCROLL_JS, x -> jsWalk(FAV_LIST_JS, json -> {
      JSONObject o = parseOrEmpty(json);
      JSONArray rows = o.optJSONArray("rows");
      int count = rows == null ? 0 : rows.length();
      int st = (count == lastCount) ? stable + 1 : 0;
      if ((st >= 3 && count > 0) || tries >= 12) {
        favTake(o);
        return;
      }
      ui.postDelayed(() -> favScroll(tries + 1, count, st), 800);
    }));
  }

  /** Builds the queue from the rows and starts with the first match. */
  private void favTake(JSONObject o) {
    if (!walking) return;
    favListLoad = false;
    JSONArray rows = o.optJSONArray("rows");
    Set<String> seen = new HashSet<>();
    if (rows != null) {
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.optJSONObject(i);
        if (row == null) continue;
        String href = row.optString("h");
        String id = midOf(href);
        String key = id.isEmpty() ? matchPathOf(href) : id;
        if (href.isEmpty() || !seen.add(key)) continue;
        Fav f = new Fav();
        f.url = href;
        f.mid = id;
        f.row = row.optString("t");
        String hn = row.optString("hn");
        String an = row.optString("an");
        f.name = (!hn.isEmpty() && !an.isEmpty()) ? hn + " - " + an : row.optString("n");
        favQueue.add(f);
      }
    }
    int footer = o.optInt("footer");
    if (footer > 0) {
      log(footer + " link(s) in the page footer (popular matches, not your favorites) left out.");
    }
    int skipped = o.optInt("skipped");
    if (skipped > 0) {
      favNotes.add(skipped + " match(es) of other sports on the favorites page were left out.");
      log(skipped + " match(es) of other sports left out.");
    }
    if (favQueue.isEmpty()) {
      favNotes.add("No football match was found on the favorites page.");
      status(o.optBoolean("login")
          ? "No football match found. You may not be logged in to Flashscore: tap Open, log in, then Scrap all."
          : "No football match found on the favorites page.");
      jsWalk(FAV_DIAG_JS, d -> log("Page text starts: " + d));
      favMatchDone(false);
      return;
    }
    status("Found " + favQueue.size() + " football match" + (favQueue.size() == 1 ? "" : "es")
        + " on your favorites. Walking them one by one.");
    for (int i = 0; i < favQueue.size(); i++) {
      log("  " + (i + 1) + ". " + shorten(favLabel(favQueue.get(i)), 70));
    }
    favIndex = 0;
    beginFavMatch();
  }

  /** Starts the walk of favorite number favIndex: the same walk as one pasted match link. */
  private void beginFavMatch() {
    if (!walking || !favMode || favIndex >= favQueue.size()) return;
    Fav f = favQueue.get(favIndex);
    resetData();
    matchUrl = baseMatchUrl(f.url);
    mid = f.mid;
    midChecked = !mid.isEmpty();
    h2hDirectTried = false;
    loadFailed = false;
    mainRec = new Rec();
    mainRec.mid = mid;
    mainRec.url = matchUrl;
    resetPanels();
    setLabel("Main match");
    showPage("Opening the page", 0, 1);
    status("Favorite " + (favIndex + 1) + " of " + favQueue.size() + ": " + shorten(favLabel(f)));
    loadThen(matchUrl, this::walkMain);
  }

  /**
   * One favorite is walked (or Stop was tapped, or the list was empty): keep its result, then go
   * on with the next favorite, or save the one file when there is none left.
   */
  private void favMatchDone(boolean notify) {
    if (mainRec != null && !favQueue.isEmpty() && favIndex < favQueue.size()) {
      Fav f = favQueue.get(favIndex);
      JSONObject one = buildResultJson();
      JSONObject favInfo = new JSONObject();
      jput(favInfo, "line", favIndex + 1);
      jput(favInfo, "name", f.name);
      jput(favInfo, "row", f.row);
      jput(one, "favorite", favInfo);
      favResults.put(one);
      int home = countComplete(homeSlots);
      int away = countComplete(awaySlots);
      int h2h = countComplete(h2hSlots);
      int overall = home + away + h2h;
      boolean ok = mainRec.complete && overall >= TARGET_TOTAL;
      if (favStop && !ok) {
        // Stop was tapped while this one was half walked: it stays in the saved file as it is
        log("Favorite " + (favIndex + 1) + " was stopped half way: kept in the file as it is.");
      }
      if (ok) favCompleteCount++;
      favLines.add(String.format(Locale.US, "%-24s %2d/%-2d %s", shorten(favLabel(f), 24), overall,
          TARGET_TOTAL, ok ? "✓" : "!"));
      String un = unavailableText();
      if (!un.isEmpty()) {
        favUnavail.append(shorten(favLabel(f), 50)).append('\n').append(un).append("\n\n");
      }
      log("Favorite " + (favIndex + 1) + " done: " + overall + " of " + TARGET_TOTAL
          + " matches complete, main match " + (mainRec.complete ? "complete" : "incomplete") + ".");
    }
    if (favStop || favIndex + 1 >= favQueue.size()) {
      endFav(notify);
      return;
    }
    favIndex++;
    ui.postDelayed(() -> beginFavMatch(), 1500);
  }

  /** Saves the one file with every walked favorite and shows the marks. */
  private void endFav(boolean notify) {
    walking = false;
    onLoaded = null;
    favListLoad = false;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    refreshScrapLabel();
    progressPanel.setVisibility(View.GONE);

    int total = favQueue.size();
    int got = favResults.length();
    StringBuilder m = new StringBuilder();
    if (got == 0) {
      favMode = false;
      resultPanel.setVisibility(View.GONE);
      if (total > 0) {
        status(favStop ? "Stopped. Nothing was collected yet." : "Nothing was collected: no match finished.");
      }
      return;
    }
    JSONObject all = new JSONObject();
    java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
    iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
    jput(all, "exportedAt", iso.format(new java.util.Date()));
    jput(all, "source", FAV_URL);
    jput(all, "totalMatches", got);
    jput(all, "matches_on_page", total);
    jput(all, "stopped_early", favStop);
    jput(all, "complete_matches", favCompleteCount);
    jput(all, "notes", toArray(favNotes));
    jput(all, "matches", favResults);
    String json;
    try {
      json = all.toString(1);
    } catch (JSONException e) {
      json = all.toString();
    }
    lastJson = json;
    lastName = "flashscore_favorites_" + (System.currentTimeMillis() / 1000) + ".json";
    lastSavedUri = null;
    saveToDownloads(lastName, json);
    badge.setVisibility(View.VISIBLE);

    m.append(String.format(Locale.US, "%-9s %2d / %-2d %s", "Favorites", favCompleteCount, total,
        favCompleteCount >= total ? "✓" : "!")).append('\n');
    for (String line : favLines) m.append(line).append('\n');
    marksView.setText(m.toString().trim());
    String un = favUnavail.toString().trim();
    unavailView.setText(un.isEmpty() ? "Unavailable tabs: none" : "Unavailable tabs\n" + un);
    resultPanel.setVisibility(View.VISIBLE);

    String summary = favCompleteCount + " of " + total + " favorites complete";
    status((favStop ? "Stopped: " : "Done: ") + summary + "."
        + (lastSavedUri != null ? " Saved to Downloads: " + lastName : ""));
    if (notify) notifyDone("Favorites scrap finished", summary + ". Tap to open Downloads.");
    favMode = false;
  }

  /** The name of a favorite: the page's own "Home - Away" label when it has one. */
  private static String favLabel(Fav f) {
    return f.name.isEmpty() ? f.row : f.name;
  }

  private static int countComplete(List<Rec> list) {
    int n = 0;
    for (Rec r : list) {
      if (r.complete) n++;
    }
    return n;
  }

  private static String markLine(String name, int ok, int total) {
    return String.format(Locale.US, "%-9s %2d / %-2d %s", name, ok, total,
        ok >= total ? "✓" : "!");
  }

  /** One block per match that has a tab that is not on its page, empty, or not scraped. */
  private String unavailableText() {
    StringBuilder sb = new StringBuilder();
    for (String n : pageNotes) sb.append("- ").append(n).append('\n');
    appendUnavailable(sb, "Main match", mainRec);
    for (Rec r : h2hSlots) appendUnavailable(sb, "H2H: " + shorten(r.rowText), r);
    for (Rec r : homeSlots) appendUnavailable(sb, homeName + ": " + shorten(r.rowText), r);
    for (Rec r : awaySlots) appendUnavailable(sb, awayName + ": " + shorten(r.rowText), r);
    return sb.toString().trim();
  }

  private static void appendUnavailable(StringBuilder sb, String title, Rec r) {
    if (r == null) return;
    if (r.done && r.missing.isEmpty() && r.emptyTabs.isEmpty()) return;
    sb.append(title).append('\n');
    if (!r.done) sb.append("   not scraped\n");
    if (!r.missing.isEmpty()) sb.append("   not on the page: ").append(join(r.missing)).append('\n');
    if (!r.emptyTabs.isEmpty()) sb.append("   empty: ").append(join(r.emptyTabs)).append('\n');
  }

  private JSONArray unavailableJson() {
    JSONArray arr = new JSONArray();
    addUnavailable(arr, "main", "Main match", mainRec);
    for (Rec r : h2hSlots) addUnavailable(arr, "h2h", r.rowText, r);
    for (Rec r : homeSlots) addUnavailable(arr, "home", r.rowText, r);
    for (Rec r : awaySlots) addUnavailable(arr, "away", r.rowText, r);
    return arr;
  }

  private static void addUnavailable(JSONArray arr, String group, String title, Rec r) {
    if (r == null) return;
    if (r.done && r.missing.isEmpty() && r.emptyTabs.isEmpty()) return;
    JSONObject o = new JSONObject();
    jput(o, "group", group);
    jput(o, "match", title);
    jput(o, "mid", r.mid);
    jput(o, "scraped", r.done);
    jput(o, "not_on_page", toArray(r.missing));
    jput(o, "empty", toArray(r.emptyTabs));
    arr.put(o);
  }

  private JSONObject recJson(Rec r) {
    JSONObject o = new JSONObject();
    jput(o, "mid", r.mid);
    jput(o, "url", r.url);
    jput(o, "row_text", r.rowText);
    jput(o, "also_in", toArray(r.groups));
    jput(o, "done", r.done);
    jput(o, "complete", r.complete);
    jput(o, "retried", r.retry);
    jput(o, "not_on_page", toArray(r.missing));
    jput(o, "empty", toArray(r.emptyTabs));
    jput(o, "tabs", r.tabs);
    return o;
  }

  private void saveToDownloads(String name, String body) {
    if (Build.VERSION.SDK_INT < 29) {
      save(name, body);
      log("Saved in the app's files folder only (this Android is older than 10).");
      return;
    }
    try {
      ContentValues v = new ContentValues();
      v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
      v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
      v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
      Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
      if (uri == null) {
        log("Could not create the file in Downloads.");
        return;
      }
      OutputStream os = getContentResolver().openOutputStream(uri);
      if (os == null) {
        log("Could not open the file in Downloads.");
        return;
      }
      os.write(body.getBytes(StandardCharsets.UTF_8));
      os.close();
      lastSavedUri = uri;
      log("Saved to Downloads: " + name);
    } catch (Exception e) {
      log("Saving to Downloads failed: " + e);
    }
  }

  /** A notification that opens the Downloads app when it is tapped. */
  private void notifyDone(String title, String text) {
    try {
      NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
      if (nm == null) return;
      Notification.Builder b;
      if (Build.VERSION.SDK_INT >= 26) {
        NotificationChannel ch = new NotificationChannel(
            CHANNEL_ID, "Scrap finished", NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(ch);
        b = new Notification.Builder(this, CHANNEL_ID);
      } else {
        b = new Notification.Builder(this);
      }
      Intent open = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
      open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      int flags = PendingIntent.FLAG_UPDATE_CURRENT;
      if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
      PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
      b.setSmallIcon(android.R.drawable.stat_sys_download_done)
          .setContentTitle(title)
          .setContentText(text)
          .setContentIntent(pi)
          .setAutoCancel(true);
      nm.notify(NOTIF_ID, b.build());
    } catch (Exception e) {
      log("Could not show the notification: " + e);
    }
  }

  // ---------------------------------------------------------------- tab records

  private JSONObject leaf(String status, String text) {
    JSONObject o = new JSONObject();
    jput(o, "status", status);
    jput(o, "text", text);
    return o;
  }

  /**
   * Records a tab: captured if it has data, empty if not. A tab that came back empty never
   * replaces data an earlier pass already captured. If the page itself says there is no data,
   * the tab is "nodata": listed as empty, but not a failure.
   */
  private void putLeaf(Rec r, JSONObject parent, String key, String name, String text, boolean empty) {
    if (empty && "captured".equals(r.state.get(name))) return;
    String st = !empty ? "captured" : (hasNoDataLine(text) ? "nodata" : "empty");
    r.state.put(name, st);
    jput(parent, key, leaf(empty ? "empty" : "captured", text));
  }

  /** Records a tab from the page text, cleaned (no header, odds, ads, news or footer). */
  private void putBody(Rec r, JSONObject parent, String key, String name, String raw) {
    String body = cleanPage(raw, false);
    putLeaf(r, parent, key, name, body, isEmptyBody(body));
  }

  /**
   * Records a tab that is not in the page's tab row. This never makes a match incomplete, and
   * it never replaces data an earlier pass captured.
   */
  private void putMissing(Rec r, JSONObject parent, String key, String name) {
    JSONObject cur = parent.optJSONObject(key);
    if (cur != null && !"missing".equals(cur.optString("status"))) return;
    r.state.put(name, "missing");
    jput(parent, key, leaf("missing", ""));
  }

  /** True when a line says there is no data ("No statistics available", and so on). */
  private static boolean hasNoDataLine(String body) {
    if (body == null) return false;
    for (String line : body.split("\n")) {
      if (NO_DATA.matcher(line.trim()).find()) return true;
    }
    return false;
  }

  /**
   * Cleans the visible text of a match page. Drops the odds and bonus block, ads, "show more"
   * buttons, video lines, the match momentum axis, the news list and everything after it
   * (footer). The tab row is always dropped. With withHeader the match header (teams,
   * score, status, round) is kept; without it the text starts where the tab content starts.
   */
  private static String cleanPage(String raw, boolean withHeader) {
    List<String> lines = new ArrayList<>();
    for (String s : (raw == null ? "" : raw).split("\n")) {
      String t = s.trim();
      if (!t.isEmpty()) lines.add(t);
    }
    int end = lines.size();
    for (int i = 0; i < lines.size(); i++) {
      String t = lines.get(i);
      if (t.equals("FLASHSCORE NEWS")
          || (t.startsWith("Follow ") && t.contains("football coverage"))) {
        end = i;
        break;
      }
    }
    // The tab row starts at the first nav label (MATCH, or SUMMARY on small matches).
    int navStart = -1;
    for (int i = 0; i < Math.min(end, 80); i++) {
      if (indexOf(NAV_LABELS, lines.get(i)) >= 0) {
        navStart = i;
        break;
      }
    }
    int bodyStart = 0;
    if (navStart >= 0) {
      boolean[] used = new boolean[NAV_LABELS.length];
      int i = navStart;
      while (i < end) {
        int k = indexOf(NAV_LABELS, lines.get(i));
        if (k < 0 || used[k]) break;
        used[k] = true;
        i++;
      }
      bodyStart = i;
    }

    StringBuilder sb = new StringBuilder();
    boolean skipOdds = false;
    for (int i = withHeader ? 0 : bodyStart; i < end; i++) {
      if (withHeader && navStart >= 0 && i >= navStart && i < bodyStart) continue;
      String t = lines.get(i);
      String up = t.toUpperCase(Locale.ROOT);
      if (skipOdds) {
        if (isHeading(t) && indexOf(ODDS_LABELS, up) < 0) {
          skipOdds = false;
        } else {
          continue;
        }
      }
      if (up.equals("ODDS") && i + 1 < end
          && indexOf(ODDS_LABELS, lines.get(i + 1).toUpperCase(Locale.ROOT)) >= 0) {
        skipOdds = true;
        continue;
      }
      if (indexOf(NOISE_LINES, up) >= 0) continue;
      if (up.equals("MATCH MOMENTUM")) {
        while (i + 1 < end && lines.get(i + 1).matches("\\d+'")) i++;
        continue;
      }
      sb.append(t).append('\n');
    }
    return sb.toString().trim();
  }

  /** True when the text has no data: nothing, or only sub-tab labels and "no data" lines. */
  private static boolean isEmptyBody(String body) {
    if (body == null) return true;
    for (String line : body.split("\n")) {
      String t = line.trim();
      if (t.isEmpty()) continue;
      if (indexOf(SUB_LABELS, t.toUpperCase(Locale.ROOT)) >= 0) continue;
      if (NO_DATA.matcher(t).find()) continue;
      return false;
    }
    return true;
  }

  private static boolean isHeading(String t) {
    return t.length() <= 40 && t.equals(t.toUpperCase(Locale.ROOT))
        && t.replaceAll("[^A-Za-z]", "").length() >= 4;
  }

  /** True when the JSON array holds this text. */
  private static boolean hasText(JSONArray a, String s) {
    if (a == null) return false;
    for (int i = 0; i < a.length(); i++) {
      if (s.equals(a.optString(i))) return true;
    }
    return false;
  }

  /** "overall" becomes "Overall". */
  private static String cap(String s) {
    return (s == null || s.isEmpty()) ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  private static int indexOf(String[] arr, String s) {
    for (int i = 0; i < arr.length; i++) {
      if (arr[i].equals(s)) return i;
    }
    return -1;
  }

  // ---------------------------------------------------------------- helpers

  private static String clickTab(String txt) {
    return CLICK_TAB_JS.replace("__TXT__", txt);
  }

  private static String clickText(String txt) {
    return CLICK_TEXT_JS.replace("__TXT__", txt);
  }

  private static String midOf(String href) {
    if (href == null) return "";
    Matcher m = Pattern.compile("[?&]mid=([A-Za-z0-9]+)").matcher(href);
    return m.find() ? m.group(1) : "";
  }

  private static JSONObject parseOrEmpty(String json) {
    try {
      return new JSONObject(json);
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  private static String unquote(String v) {
    if (v == null || v.equals("null")) return "";
    try {
      Object o = new JSONTokener(v).nextValue();
      return o == null ? "" : String.valueOf(o);
    } catch (JSONException e) {
      return v;
    }
  }

  private static void jput(JSONObject o, String k, Object v) {
    try {
      o.put(k, v);
    } catch (JSONException ignored) {
      // nothing to do
    }
  }

  private static JSONArray toArray(List<String> list) {
    JSONArray a = new JSONArray();
    for (String s : list) a.put(s);
    return a;
  }

  private static String join(List<String> list) {
    return join(list, ", ");
  }

  private static String join(List<String> list, String sep) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < list.size(); i++) {
      if (i > 0) sb.append(sep);
      sb.append(list.get(i));
    }
    return sb.toString();
  }

  private static String shorten(String s) {
    return shorten(s, 60);
  }

  private static String shorten(String s, int max) {
    if (s == null) return "";
    return s.length() > max ? s.substring(0, max) + "..." : s;
  }

  /** Only used on Android 9 and older, where Downloads is not reachable. */
  private void save(String name, String body) {
    try {
      File dir = getExternalFilesDir(null);
      if (dir == null) dir = getFilesDir();
      FileOutputStream fos = new FileOutputStream(new File(dir, name));
      fos.write(body.getBytes(StandardCharsets.UTF_8));
      fos.close();
    } catch (Exception e) {
      log("Could not save " + name + ": " + e);
    }
  }

  private void log(String line) {
    synchronized (logBuf) {
      logBuf.append(line).append('\n');
    }
    ui.post(() -> {
      synchronized (logBuf) {
        logView.setText(logBuf.toString());
      }
      scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    });
  }
}
// END OF FILE FlashscoreActivity.java (v3.1)
