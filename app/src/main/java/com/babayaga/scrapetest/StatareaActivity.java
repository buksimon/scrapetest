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
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BABAYAGA Statarea walker, app v1.0: two pages in one app. Statarea replaces Flashscore.
 * No Core.java, no SportyBet file, no login.
 *
 *  Page 1  Date and time only. Date: empty = today, as Statarea shows it for your time zone, or
 *          type YYYY-MM-DD. Time: From and To (24-hour), e.g. 09:30 to 15:30. Empty = the whole day.
 *          Next goes to Page 2.
 *  Page 2  The app opens statarea.com/predictions, clicks "start time" in the sort, reads the list and
 *          shows the matches that start inside your time range, with cups, friendlies, country
 *          (national team) matches and non-UEFA "Champions League" matches dropped. UEFA Champions
 *          League, Europa League and Conference League matches stay.
 *          Scrap all   walks those matches one after the other (it turns into Stop while it runs).
 *          Link space  paste one Statarea compare link and tap Scrap link for a single match.
 *          Download    the file is saved to Downloads as soon as a scrap ends; this confirms it.
 *          Home        top-left corner, back to Page 1.
 *
 * WHAT IS COLLECTED per match (all from its Statarea compare page, one page load):
 *  - The main match: teams, competition, date, start time.
 *  - The 2 latest head-to-head matches that have FULL data (half-time score, and every goal and
 *    card with minute and team). Cups, friendlies and country matches are never taken.
 *  - The last 10 matches of each team on the page, league matches only (cups, friendlies and
 *    country matches dropped; "whatever league matches exist", never padded). Each has full-time
 *    score, half-time score, goals, penalty goals, yellow and red cards with minutes.
 *  - The league table (Overall, Home, Away), the two teams marked match_team.
 *  UEFA matches: kept in a match list; in a team's history or the head-to-head they are kept only
 *  when the match being scraped is itself a UEFA match.
 *
 * Filter rules, in this order (the same JavaScript runs on the list page and the compare page):
 *   country match (a team named like its country: Romania (Romania), also U17/U21/(w))  -> dropped
 *   friendlies                                                                          -> dropped
 *   Champions / Europa / Conference League, UEFA Cup: UEFA when the name says UEFA/Europe, or
 *     when the label is the plain "International - ..." and both teams are from a UEFA country;
 *     AFC/CAF/CONCACAF/CONMEBOL/OFC or non-UEFA teams                                    -> dropped
 *   cups (cup, copa, coupe, pokal, taca, coppa, beker, kupa, puchar, trophy, shield...)  -> dropped
 *   anything else                                                                       -> league data
 *
 * Files: StatareaActivity.java (this one), and in app/src/main/assets: babayaga_wordmark.png and
 * babayaga_bg.gif (the app also runs without them). Core.java is not used and can be deleted.
 *
 * For the notification on Android 13+, AndroidManifest.xml needs
 *   <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
 * and, as before, <uses-permission android:name="android.permission.INTERNET" />.
 */
public class StatareaActivity extends Activity {

  // ---------------------------------------------------------------- theme

  private static final int BLACK = 0xFF000000;
  private static final int GREEN = 0xFF39FF6B;
  private static final int GREEN_HINT = 0x9939FF6B;
  private static final int GREEN_DIM = 0x3339FF6B;
  private static final int RED = 0xFFFF3B3B;
  private static final int WHITE = 0xFFFFFFFF;

  private static final String APP_NAME = "BABAYAGA Statarea walker v1.0";

  /** No date: Statarea opens today's date itself (for the time zone it detects). */
  private static final String START_URL = "https://www.statarea.com/predictions";
  private static final String DATE_URL = "https://www.statarea.com/predictions/date/%s/starttime";

  private static final String CHANNEL_ID = "scrap_done";
  private static final int NOTIF_ID = 7;
  private static final int REQ_NOTIF = 11;

  /** A page that does not load is opened again, up to this many tries in all. */
  private static final int MAX_ATTEMPTS = 3;

  /** Ad and tracking hosts: their requests are cut, so the page loads faster and no ad can cover it. */
  private static final String[] AD_HOSTS = {
      "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
      "adservice.google.", "amazon-adsystem.com", "adnxs.com", "taboola.com", "outbrain.com",
      "criteo.", "pubmatic.com", "rubiconproject.com", "openx.net", "smartadserver.com",
      "adsafeprotected.com", "moatads.com", "2mdn.net", "teads.tv", "casalemedia.com",
      "adform.net", "yieldmo.com", "gumgum.com", "sharethrough.com", "adsystem.com"};

  private static final Pattern IMG_PATH = Pattern.compile("(?i)\\.(png|jpe?g|gif|webp|svg|ico)$");
  private static final Pattern LINK = Pattern.compile("https?://\\S+");
  private static final Pattern TIME = Pattern.compile("^(\\d{1,2})[:.](\\d{2})$");
  private static final Pattern DATE = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})$");
  private static final Pattern PAIR = Pattern.compile("/compare/teams/([^/?#]+)/([^/?#]+)");

  // ---------------------------------------------------------------- page scripts
  //
  // Written and tested in Chromium against the saved Statarea pages. Each one is a single
  // expression that returns a JSON string (or a plain word).

  /** Waits for the match list: rows, sorted by start time yet, cookie box. */
  private static final String READY_LIST_JS =
      "(function(){try{\n"
        + "var rows=document.querySelectorAll('.competition[id] .match[id]').length;\n"
        + "var sl=null;var as=document.querySelectorAll('a');\n"
        + "for(var i=0;i<as.length;i++){if((as[i].textContent||'').replace(/\\s+/g,' ').trim().toLowerCase()==='start time'){sl=as[i];break;}}\n"
        + "return JSON.stringify({rows:rows,rs:document.readyState,path:location.pathname,sorted:location.pathname.indexOf('/starttime')>=0,\n"
        + " hasLink:!!sl,cookie:!!document.getElementById('usercookieagreement'),len:(document.body?document.body.innerText.length:0)});\n"
        + "}catch(err){return JSON.stringify({rows:0,rs:'',err:String(err)});}})()";

  /** Reads the whole match list with the competition kind of every row. */
  private static final String LIST_JS =
      "(function(){try{\n"
        + "function norm(s){return (s||'').replace(/\\s+/g,' ').trim();}\n"
        + "function strip(s){try{return (s||'').normalize('NFD').replace(/[\\u0300-\\u036f]/g,'');}catch(e){return s||'';}}\n"
        + "function nn(s){return strip(s).toLowerCase().replace(/&/g,' and ').replace(/[^a-z0-9 ]+/g,' ').replace(/\\s+/g,' ').trim();}\n"
        + "var UEFA_LIST=' albania andorra armenia austria azerbaijan belarus belgium bosnia and herzegovina bulgaria croatia cyprus czech republic czechia denmark england estonia faroe islands finland france georgia germany gibraltar greece hungary iceland ireland republic of ireland israel italy kazakhstan kosovo latvia liechtenstein lithuania luxembourg malta moldova montenegro netherlands north macedonia macedonia northern ireland norway poland portugal romania russia san marino scotland serbia slovakia slovenia spain sweden switzerland turkey turkiye ukraine wales ';\n"
        + "function isUefaCountry(c){var k=nn(c);return k.length>0&&UEFA_LIST.indexOf(' '+k+' ')>=0;}\n"
        + "function parseTeamSeg(seg){var s;try{s=decodeURIComponent(seg);}catch(e){s=seg;}\n"
        + "  s=s.replace(/\\+/g,' ').trim();var m=/^(.*)\\s\\(([^()]*)\\)$/.exec(s);\n"
        + "  return m?{name:norm(m[1]),country:norm(m[2])}:{name:norm(s),country:''};}\n"
        + "function teamFromHref(h){var m=/\\/team\\/view\\/([^\\/?#]+)/.exec(h||'');return m?parseTeamSeg(m[1]):{name:'',country:''};}\n"
        + "function pairFromHref(h){var m=/\\/compare\\/teams\\/([^\\/?#]+)\\/([^\\/?#]+)/.exec(h||'');\n"
        + "  return m?{home:parseTeamSeg(m[1]),away:parseTeamSeg(m[2])}:null;}\n"
        + "function isNat(t){var n=nn(t.name),c=nn(t.country);if(!n||!c)return false;if(n===c)return true;\n"
        + "  if(n.indexOf(c+' ')===0){var r=n.slice(c.length+1);\n"
        + "    return /^(u ?\\d{2}|under \\d{2}|w|women|womens|olympic|olympics|olympic team|youth)( .*)?$/.test(r);}\n"
        + "  return false;}\n"
        + "var CUP_RE=/CUP|COPA|COUPE|POKAL|POHAR|TACA|COPPA|BEKER|KUPA|KUBOK|PUCHAR|TROPH|SHIELD|\\bKUP\\b/;\n"
        + "function kindOf(comp,teams){var u=strip(comp).toUpperCase();var i;\n"
        + "  for(i=0;i<teams.length;i++){if(isNat(teams[i]))return 'country';}\n"
        + "  if(/FRIENDL/.test(u))return 'friendly';\n"
        + "  if(/CHAMPIONS LEAGUE|EUROPA LEAGUE|CONFERENCE LEAGUE|UEFA CUP/.test(u)){\n"
        + "    if(/\\b(AFC|CAF|CONCACAF|CONMEBOL|OFC|ARAB|ASIAN|AFRICA)/.test(u))return 'nonuefa';\n"
        + "    if(/UEFA|EUROPE/.test(u))return 'uefa';\n"
        + "    for(i=0;i<teams.length;i++){if(!isUefaCountry(teams[i].country))return 'nonuefa';}\n"
        + "    return 'uefa';}\n"
        + "  if(CUP_RE.test(u))return 'cup';\n"
        + "  return 'league';}\n"
        + "\n"
        + "var res={url:location.href,path:location.pathname,date:'',tz:'',rows:[]};\n"
        + "var dm=/\\/predictions\\/date\\/(\\d{4}-\\d{2}-\\d{2})/.exec(location.href);if(dm)res.date=dm[1];\n"
        + "var tg=document.querySelector('.timezonenavigator .value .gmt'),tn=document.querySelector('.timezonenavigator .value .zoneastext');\n"
        + "res.tz=norm((tg?tg.textContent:'')+' '+(tn?tn.textContent:''));\n"
        + "var blocks=document.querySelectorAll('.competition[id]');\n"
        + "function addRows(root,comp){var ms=root.querySelectorAll('.match[id]');\n"
        + "  for(var k=0;k<ms.length;k++){var mt=ms[k];\n"
        + "    var oh=mt.querySelector('.ownheader');\n"
        + "    var dt=/(\\d{4}-\\d{2}-\\d{2})\\s+(\\d{1,2}:\\d{2})/.exec(oh?oh.textContent:'');\n"
        + "    var te=mt.querySelector('.date');\n"
        + "    var time=dt?dt[2]:norm(te?te.textContent:'');\n"
        + "    var ha=mt.querySelector('.hostteam .name a'),aa=mt.querySelector('.guestteam .name a');\n"
        + "    var hg=mt.querySelector('.hostteam .goals'),ag=mt.querySelector('.guestteam .goals');\n"
        + "    var url=ha?ha.href:(aa?aa.href:'');\n"
        + "    var pr=pairFromHref(url);\n"
        + "    var home=ha?norm(ha.textContent):'',away=aa?norm(aa.textContent):'';\n"
        + "    var ht=pr?pr.home:{name:home,country:''},at=pr?pr.away:{name:away,country:''};\n"
        + "    var hs=hg?norm(hg.textContent):'',as=ag?norm(ag.textContent):'';\n"
        + "    var min=-1;var tm=/^(\\d{1,2}):(\\d{2})$/.exec(time);if(tm)min=parseInt(tm[1],10)*60+parseInt(tm[2],10);\n"
        + "    res.rows.push({id:mt.id,comp:comp,date:dt?dt[1]:res.date,time:time,mins:min,\n"
        + "      home:home,away:away,hc:ht.country,ac:at.country,url:url,\n"
        + "      score:(/^\\d+$/.test(hs)&&/^\\d+$/.test(as))?(hs+'-'+as):'',\n"
        + "      kind:kindOf(comp,[ht,at])});}}\n"
        + "if(blocks.length>0){for(var c=0;c<blocks.length;c++){var cn=blocks[c].querySelector('.header .name');\n"
        + "  addRows(blocks[c],cn?norm(cn.textContent):'');}}\n"
        + "else{addRows(document,'');}\n"
        + "if(!res.date&&res.rows.length>0)res.date=res.rows[0].date;\n"
        + "return JSON.stringify(res);\n"
        + "}catch(err){return JSON.stringify({rows:[],err:String(err)});}})()";

  /** Taps the cookie box away. */
  private static final String COOKIE_JS =
      "(function(){try{var b=document.getElementById('usercookieagreement');\n"
        + "if(b&&b.offsetParent!==null){b.click();return 'ok';}return 'none';}catch(err){return 'none';}})()";

  /** Taps "start time" in the sort. */
  private static final String CLICK_SORT_JS =
      "(function(){try{\n"
        + "if(location.pathname.indexOf('/starttime')>=0)return 'already';\n"
        + "var as=document.querySelectorAll('a');\n"
        + "for(var i=0;i<as.length;i++){if((as[i].textContent||'').replace(/\\s+/g,' ').trim().toLowerCase()==='start time'){as[i].click();return 'clicked';}}\n"
        + "return 'notfound';\n"
        + "}catch(err){return 'error';}})()";

  /** Waits for a compare page. */
  private static final String READY_COMPARE_JS =
      "(function(){try{\n"
        + "var items=document.querySelectorAll('.matchitem').length;\n"
        + "var st=document.querySelectorAll('.standingrow').length;\n"
        + "var s=document.body?document.body.innerText:'';var h=0;for(var i=0;i<s.length;i++){h=((h<<5)-h+s.charCodeAt(i))|0;}\n"
        + "return JSON.stringify({url:location.href,items:items,standing:st,rs:document.readyState,h:h,n:s.length,\n"
        + " teams:document.querySelectorAll('.lastteamsmatches .halfcontainer').length,\n"
        + " cookie:!!document.getElementById('usercookieagreement')});\n"
        + "}catch(err){return JSON.stringify({items:0,rs:'',err:String(err)});}})()";

  /** Reads a compare page: head-to-head, last 10 of each team, league table. */
  private static final String COMPARE_JS =
      "(function(){try{\n"
        + "function norm(s){return (s||'').replace(/\\s+/g,' ').trim();}\n"
        + "function strip(s){try{return (s||'').normalize('NFD').replace(/[\\u0300-\\u036f]/g,'');}catch(e){return s||'';}}\n"
        + "function nn(s){return strip(s).toLowerCase().replace(/&/g,' and ').replace(/[^a-z0-9 ]+/g,' ').replace(/\\s+/g,' ').trim();}\n"
        + "var UEFA_LIST=' albania andorra armenia austria azerbaijan belarus belgium bosnia and herzegovina bulgaria croatia cyprus czech republic czechia denmark england estonia faroe islands finland france georgia germany gibraltar greece hungary iceland ireland republic of ireland israel italy kazakhstan kosovo latvia liechtenstein lithuania luxembourg malta moldova montenegro netherlands north macedonia macedonia northern ireland norway poland portugal romania russia san marino scotland serbia slovakia slovenia spain sweden switzerland turkey turkiye ukraine wales ';\n"
        + "function isUefaCountry(c){var k=nn(c);return k.length>0&&UEFA_LIST.indexOf(' '+k+' ')>=0;}\n"
        + "function parseTeamSeg(seg){var s;try{s=decodeURIComponent(seg);}catch(e){s=seg;}\n"
        + "  s=s.replace(/\\+/g,' ').trim();var m=/^(.*)\\s\\(([^()]*)\\)$/.exec(s);\n"
        + "  return m?{name:norm(m[1]),country:norm(m[2])}:{name:norm(s),country:''};}\n"
        + "function teamFromHref(h){var m=/\\/team\\/view\\/([^\\/?#]+)/.exec(h||'');return m?parseTeamSeg(m[1]):{name:'',country:''};}\n"
        + "function pairFromHref(h){var m=/\\/compare\\/teams\\/([^\\/?#]+)\\/([^\\/?#]+)/.exec(h||'');\n"
        + "  return m?{home:parseTeamSeg(m[1]),away:parseTeamSeg(m[2])}:null;}\n"
        + "function isNat(t){var n=nn(t.name),c=nn(t.country);if(!n||!c)return false;if(n===c)return true;\n"
        + "  if(n.indexOf(c+' ')===0){var r=n.slice(c.length+1);\n"
        + "    return /^(u ?\\d{2}|under \\d{2}|w|women|womens|olympic|olympics|olympic team|youth)( .*)?$/.test(r);}\n"
        + "  return false;}\n"
        + "var CUP_RE=/CUP|COPA|COUPE|POKAL|POHAR|TACA|COPPA|BEKER|KUPA|KUBOK|PUCHAR|TROPH|SHIELD|\\bKUP\\b/;\n"
        + "function kindOf(comp,teams){var u=strip(comp).toUpperCase();var i;\n"
        + "  for(i=0;i<teams.length;i++){if(isNat(teams[i]))return 'country';}\n"
        + "  if(/FRIENDL/.test(u))return 'friendly';\n"
        + "  if(/CHAMPIONS LEAGUE|EUROPA LEAGUE|CONFERENCE LEAGUE|UEFA CUP/.test(u)){\n"
        + "    if(/\\b(AFC|CAF|CONCACAF|CONMEBOL|OFC|ARAB|ASIAN|AFRICA)/.test(u))return 'nonuefa';\n"
        + "    if(/UEFA|EUROPE/.test(u))return 'uefa';\n"
        + "    for(i=0;i<teams.length;i++){if(!isUefaCountry(teams[i].country))return 'nonuefa';}\n"
        + "    return 'uefa';}\n"
        + "  if(CUP_RE.test(u))return 'cup';\n"
        + "  return 'league';}\n"
        + "\n"
        + "var G=window;\n"
        + "var res={url:location.href,title:document.title,home:{name:'',country:''},away:{name:'',country:''}};\n"
        + "var pr=pairFromHref(location.href);if(pr){res.home=pr.home;res.away=pr.away;}\n"
        + "function txt(e){return e?norm(e.textContent):'';}\n"
        + "function iv(s){var t=norm(s);return /^\\d+$/.test(t)?parseInt(t,10):null;}\n"
        + "function minuteOf(s){var m=/^(\\d+)(?:\\+(\\d+))?'/.exec(norm(s));if(!m)return null;return parseInt(m[1],10)+(m[2]?parseInt(m[2],10)/100:0);}\n"
        + "function typeOf(el){var c=norm(el?el.className:'').split(' ')[0];\n"
        + "  if(c==='goal')return 'goal';if(c==='penalty')return 'penalty_goal';\n"
        + "  if(c==='ycard')return 'yellow_card';if(c==='rcard')return 'red_card';return c||'event';}\n"
        + "function readItem(mi){\n"
        + "  var comp=txt(mi.querySelector('.competition'));\n"
        + "  var date=txt(mi.querySelector('.date'));\n"
        + "  var mt=mi.querySelector('.match');\n"
        + "  var hn=mt?mt.querySelector('.hostteam .name'):null,gn=mt?mt.querySelector('.guestteam .name'):null;\n"
        + "  var ha=hn?hn.querySelector('a'):null,ga=gn?gn.querySelector('a'):null;\n"
        + "  var ht=teamFromHref(ha?ha.href:''),gt=teamFromHref(ga?ga.href:'');\n"
        + "  if(!ht.name)ht.name=txt(ha);if(!gt.name)gt.name=txt(ga);\n"
        + "  var hg=mt?iv(txt(mt.querySelector('.hostteam .goals'))):null;\n"
        + "  var gg=mt?iv(txt(mt.querySelector('.guestteam .goals'))):null;\n"
        + "  var focus=(hn&&/\\bbold\\b/.test(hn.className))?'home':((gn&&/\\bbold\\b/.test(gn.className))?'away':'');\n"
        + "  var hh=mi.querySelectorAll('.details .info .holder .goals');\n"
        + "  var half=hh.length>=2?[iv(hh[0].textContent),iv(hh[1].textContent)]:null;\n"
        + "  if(half&&(half[0]===null||half[1]===null))half=null;\n"
        + "  var evs=[];var acts=mi.querySelectorAll('.details .action');var goalsSeen=0;\n"
        + "  for(var a=0;a<acts.length;a++){var ac=acts[a];\n"
        + "    var side=ac.querySelector('.hostteam')?'home':(ac.querySelector('.guestteam')?'away':'');\n"
        + "    var ma=ac.querySelector('.matchaction > div');var type=typeOf(ma);\n"
        + "    var pl=txt(ac.querySelector('.player'));\n"
        + "    var m=/^(\\d+(?:\\+\\d+)?)'\\s*(.*)$/.exec(pl);\n"
        + "    evs.push({minute:minuteOf(pl),min_text:m?m[1]:'',player:m?m[2]:pl,side:side,type:type});\n"
        + "    if(/goal|penalty/.test(type)&&!/miss/.test(type))goalsSeen++;}\n"
        + "  var total=(hg!==null&&gg!==null)?(hg+gg):null;\n"
        + "  var full=!!half&&total!==null&&goalsSeen>=total;\n"
        + "  var kind=kindOf(comp,[ht,gt]);\n"
        + "  return {competition:comp,date:date,home:ht,away:gt,ft:(hg!==null&&gg!==null)?[hg,gg]:null,\n"
        + "    ht:half,events:evs,full:full,focus:focus,kind:kind};}\n"
        + "function part(sr,cls,withGd){var e=sr.querySelector('.'+cls);if(!e)return null;\n"
        + "  var o={w:iv(txt(e.querySelector('.wins'))),d:iv(txt(e.querySelector('.draws'))),l:iv(txt(e.querySelector('.loses'))),\n"
        + "    gf:iv(txt(e.querySelector('.goals.host'))),ga:iv(txt(e.querySelector('.goals.guest')))};\n"
        + "  if(withGd){var g=txt(e.querySelector('.goaldiff'));o.gd=/^-?\\d+$/.test(g)?parseInt(g,10):g;}return o;}\n"
        + "// next match blocks\n"
        + "var next=[];var nb=document.querySelectorAll('.teamsnextmatches [itemscope]');\n"
        + "for(var n=0;n<nb.length;n++){var b=nb[n];if(!b.querySelector('.competition'))continue;\n"
        + "  next.push({competition:txt(b.querySelector('.competition')),start:txt(b.querySelector('.starttime')),\n"
        + "    home:txt(b.querySelector('[itemprop=\"homeTeam\"]')),away:txt(b.querySelector('[itemprop=\"awayTeam\"]'))});}\n"
        + "res.next=next;\n"
        + "var main=null;for(var q=0;q<next.length;q++){\n"
        + "  if(nn(next[q].home)===nn(res.home.name)&&nn(next[q].away)===nn(res.away.name)){main=next[q];break;}}\n"
        + "var mainComp=(typeof G.__SA_COMP==='string'&&G.__SA_COMP)?G.__SA_COMP:(main?main.competition:'');\n"
        + "var mainDate=(typeof G.__SA_DATE==='string'&&G.__SA_DATE)?G.__SA_DATE:(main?main.start.slice(0,10):'');\n"
        + "var mainKind=mainComp?kindOf(mainComp,[res.home,res.away]):'league';\n"
        + "res.main={competition:mainComp,date:mainDate,start:main?main.start:'',kind:mainKind};\n"
        + "function allowed(k){return k==='league'||(mainKind==='uefa'&&k==='uefa');}\n"
        + "function isMain(it){return mainDate&&it.date===mainDate&&nn(it.home.name)===nn(res.home.name)&&nn(it.away.name)===nn(res.away.name);}\n"
        + "function tally(t,k){t[k]=(t[k]||0)+1;}\n"
        + "// head-to-head: the 2 latest allowed matches with full data\n"
        + "var hItems=document.querySelectorAll('.matchbtwteams .matchitem');\n"
        + "var h2h=[];var hDrop={};var hNotFull=0;\n"
        + "for(var i=0;i<hItems.length;i++){var it=readItem(hItems[i]);\n"
        + "  if(isMain(it))continue;\n"
        + "  if(!allowed(it.kind)){tally(hDrop,it.kind);continue;}\n"
        + "  if(!it.full){hNotFull++;continue;}\n"
        + "  if(h2h.length<2)h2h.push(it);}\n"
        + "res.h2h={matches:h2h,on_page:hItems.length,dropped:hDrop,not_full:hNotFull};\n"
        + "// last 10 of each team: the page block, cups etc. dropped\n"
        + "var halves=document.querySelectorAll('.lastteamsmatches .halfcontainer');var last=[];\n"
        + "for(var h=0;h<halves.length;h++){var hc=halves[h];\n"
        + "  var team=txt(hc.querySelector('.caption .name'));\n"
        + "  var its=hc.querySelectorAll('.matchitem');var rows=[];var drop={};\n"
        + "  for(var j=0;j<its.length;j++){var r=readItem(its[j]);\n"
        + "    if(isMain(r))continue;\n"
        + "    if(!allowed(r.kind)){tally(drop,r.kind);continue;}\n"
        + "    rows.push(r);}\n"
        + "  last.push({team:team,on_page:its.length,kept:rows.length,dropped:drop,matches:rows});}\n"
        + "res.last=last;\n"
        + "// league tables\n"
        + "var tabs=[];var td=document.querySelectorAll('.teamstandings .data');\n"
        + "for(var t=0;t<td.length;t++){var d=td[t];var rws=[];var legend=[];var lines=[];\n"
        + "  var srs=d.querySelectorAll('.standingrow');\n"
        + "  for(var s=0;s<srs.length;s++){var sr=srs[s];\n"
        + "    if(/\\blegend\\b/.test(sr.className)){legend.push(norm((sr.innerText||sr.textContent||'').replace(/\\n+/g,' | ')));continue;}\n"
        + "    var nm=sr.querySelector('.common .name a');\n"
        + "    var row={rank:iv(txt(sr.querySelector('.common .pos'))),team:txt(nm),mp:iv(txt(sr.querySelector('.common .matches'))),\n"
        + "      pts:iv(txt(sr.querySelector('.common2 .points'))),overall:part(sr,'overall',true),home:part(sr,'home',false),away:part(sr,'away',false)};\n"
        + "    if(/\\bhighlite\\b/.test(sr.className))row.match_team=true;\n"
        + "    rws.push(row);\n"
        + "    lines.push(row.rank+'. '+row.team+' | MP '+row.mp+' | '+(row.overall?row.overall.w+'-'+row.overall.d+'-'+row.overall.l+' '+row.overall.gf+':'+row.overall.ga:'')+' | '+row.pts+' pts'+(row.match_team?'  <':''));}\n"
        + "  tabs.push({competition:txt(d.querySelector('.competition')),rows:rws,legend:legend,text:lines.join('\\n')});}\n"
        + "res.standings=tabs;\n"
        + "return JSON.stringify(res);\n"
        + "}catch(err){return JSON.stringify({err:String(err)});}})()";


  // ---------------------------------------------------------------- state

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final StringBuilder logBuf = new StringBuilder();
  private final AtomicInteger blocked = new AtomicInteger();

  // page 1
  private EditText dateInput;
  private EditText fromInput;
  private EditText toInput;
  private TextView p1Status;

  // the settings taken from page 1
  private String rangeDate = "";
  private int rangeFrom = 0;
  private int rangeTo = 24 * 60 - 1;

  // page 2
  private Button homeBtn;
  private Button scrapAllBtn;
  private Button scrapLinkBtn;
  private EditText linkInput;
  private TextView badge;
  private TextView statusView;
  private TextView listView;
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
  private TextView notesView;
  private WebView webView;
  private TextView logView;
  private ScrollView scroll;

  private ImageView bgView;
  private final ScrollView[] pages = new ScrollView[3];
  private int curPage = 1;
  private boolean skipList = false;

  // work state (touched on the UI thread; busy is also read by the WebView's own threads)
  private volatile boolean busy = false;
  private boolean scraping = false;
  private int opToken = 0;
  private boolean loadError = false;

  // the list of matches in the time range
  private final List<Item> queue = new ArrayList<>();
  private final List<String[]> dropped = new ArrayList<>();
  private String listDate = "";
  private String listTz = "";
  private int outsideRange = 0;
  private boolean listReady = false;

  // the scrap: its own list, so a single-link scrap never replaces the time-range list above
  private final List<Item> work = new ArrayList<>();
  private boolean singleMode = false;
  private int queueIndex = 0;
  private String prevKey = "";
  private JSONArray results = new JSONArray();
  private final List<String> notes = new ArrayList<>();
  private int failCount = 0;
  private int h2hFullCount = 0;
  private int tableMissing = 0;

  // the last saved result, for the Download button
  private String lastJson = "";
  private String lastName = "";
  private Uri lastSavedUri;

  /** One match to scrap: its Statarea compare page. */
  private static class Item {
    String url = "";
    String id = "";
    String home = "";
    String away = "";
    String comp = "";
    String date = "";
    String time = "";
    int mins = -1;
    String kind = "";
  }

  /** A thin progress bar: a filled part and the rest, sized by weight. */
  private static class Bar {
    LinearLayout track;
    View fill;
    View rest;
  }

  /** The state of one "wait until the page is there" loop. */
  private static class Poll {
    final int token;
    int tries;
    int stable;
    int lastHash = -1;
    int attempt;
    boolean clicked;
    int waitSorted;

    Poll(int token) {
      this.token = token;
    }
  }

  private interface ItemDone {
    void run(JSONObject match);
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

    root.addView(caption("Page 2 \u00b7 Statarea"), fullWidth(dp(10)));

    // the current step, in plain words
    statusView = new TextView(this);
    statusView.setText("Ready.");
    statusView.setTextColor(GREEN);
    statusView.setTextSize(17f);
    root.addView(statusView, fullWidth(dp(10)));

    // Scrap all + Download on one row
    scrapAllBtn = makePill("Scrap all", v -> {
      if (scraping) stopScrap();
      else startScrapAll();
    });
    setScrapAllEnabled(false);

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
    root.addView(buttonRow(scrapAllBtn, downloadWrap), fullWidth(dp(6)));

    // the link space: one match
    linkInput = makeInput("Paste one Statarea match link here");
    linkInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    root.addView(linkInput, fullWidth(dp(8)));
    scrapLinkBtn = makePill("Scrap link", v -> startScrapLink());
    root.addView(scrapLinkBtn, fullWidth(dp(12)));

    // progress: only while scraping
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
    marksView.setTextSize(17f);
    marksView.setTypeface(Typeface.MONOSPACE);
    resultPanel.addView(marksView, fullWidth(dp(12)));
    notesView = new TextView(this);
    notesView.setTextColor(GREEN_HINT);
    notesView.setTextSize(13f);
    notesView.setTextIsSelectable(true);
    resultPanel.addView(notesView, fullWidth(0));
    root.addView(resultPanel, fullWidth(dp(8)));

    // the list of matches in the time range
    listView = new TextView(this);
    listView.setTextColor(GREEN);
    listView.setTextSize(13f);
    listView.setTypeface(Typeface.MONOSPACE);
    listView.setTextIsSelectable(true);
    root.addView(listView, fullWidth(dp(8)));

    // the browser: hidden until used, then small and dimmed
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
        if (busy && request != null && request.isForMainFrame()) {
          loadError = true;
          log("   the page gave an error");
        }
      }

      @Override
      public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        try {
          String host = request.getUrl().getHost();
          if (host != null && !host.toLowerCase(Locale.US).endsWith("statarea.com")) {
            log("   blocked a jump to " + host);
            return true;
          }
        } catch (Throwable t) {
          // let it through
        }
        return false;
      }

      @Override
      public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        try {
          Uri u = request.getUrl();
          String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
          boolean ad = false;
          for (String h : AD_HOSTS) {
            if (host.contains(h)) {
              ad = true;
              break;
            }
          }
          String path = u.getPath() == null ? "" : u.getPath();
          boolean img = busy && !request.isForMainFrame() && IMG_PATH.matcher(path).find();
          if (ad || img) {
            blocked.incrementAndGet();
            return new WebResourceResponse("text/plain", "UTF-8",
                new ByteArrayInputStream(new byte[0]));
          }
        } catch (Throwable t) {
          // let it through
        }
        return super.shouldInterceptRequest(view, request);
      }

      @Override
      public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (!busy && url != null && !"about:blank".equals(url)) log("Loaded: " + url);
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

    // the two pages, the wordmark, the Home button and the background; page 2 is built above
    buildShell(root);
    registerBack();

    // Android 13+ asks before a notification can show.
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
        != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
    }

    // A Statarea compare link sent with another app's Share button: scrap that one match.
    Intent in = getIntent();
    if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
      String shared = in.getStringExtra(Intent.EXTRA_TEXT);
      if (shared != null) {
        Matcher m = LINK.matcher(shared);
        if (m.find() && m.group().contains("statarea.com/compare/teams/")) {
          linkInput.setText(m.group());
          skipList = true;
          goTo(2);
          log("Received shared link:\n" + m.group());
          startScrapLink();
        }
      }
    }
  }

  @Override
  public void onBackPressed() {
    handleBack();
  }

  /** Back: Page 2 goes to Page 1; on Page 1 it leaves the app. Nothing while something runs. */
  private void handleBack() {
    if (curPage > 1) {
      if (busy) {
        Toast.makeText(this, "Something is running. Wait or tap Stop first.", Toast.LENGTH_SHORT).show();
      } else {
        goTo(1);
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
      CookieManager.getInstance().flush();     // the cookie answer stays
    } catch (Exception e) {
      // nothing to do
    }
  }

  // ================================================================ the two pages
  //
  //  Page 1  date and time only
  //  Page 2  the list of matches in the time range, Scrap all, the link space, Download
  //
  // The Home button is at the top-left corner of Page 2. The wordmark is at the top centre.

  private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
  private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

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

    // the wordmark: top centre of every page. The Home button: top-left, on Page 2 only.
    FrameLayout head = new FrameLayout(this);
    head.setPadding(dp(16), dp(10), dp(16), dp(4));
    Bitmap wm = loadAssetBitmap("babayaga_wordmark.png", 1100);
    if (wm != null) {
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(wm);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
      FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(MATCH, dp(60), Gravity.CENTER);
      wlp.setMargins(dp(84), 0, dp(84), 0);
      head.addView(iv, wlp);
    } else {
      TextView t = new TextView(this);
      t.setText("BABAYAGA");
      t.setTextColor(GREEN);
      t.setTextSize(30f);
      t.setGravity(Gravity.CENTER);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      head.addView(t, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
    }
    homeBtn = makePill("Home", v -> goHome());
    homeBtn.setMinHeight(dp(38));
    homeBtn.setMinimumHeight(dp(38));
    homeBtn.setTextSize(14f);
    homeBtn.setPadding(dp(16), 0, dp(16), 0);
    homeBtn.setVisibility(View.INVISIBLE);
    head.addView(homeBtn, new FrameLayout.LayoutParams(WRAP, dp(40), Gravity.START | Gravity.CENTER_VERTICAL));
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
    homeBtn.setVisibility(n == 2 ? View.VISIBLE : View.INVISIBLE);
    if (n == 2) enterPage2();
  }

  private void goHome() {
    if (curPage == 1) return;
    if (busy) {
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

  /** A green-outline box to type in. */
  private EditText makeInput(String hint) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(GREEN_HINT);
    e.setTextColor(GREEN);
    e.setTextSize(17f);
    e.setSingleLine(true);
    e.setBackground(pill(0x00000000, GREEN, dp(14)));
    e.setPadding(dp(14), dp(10), dp(14), dp(10));
    return e;
  }

  // ---------------------------------------------------------------- page 1: date and time

  private View buildPage1() {
    LinearLayout c = pageBox();
    c.addView(caption("Page 1 \u00b7 Date and time"), fullWidth(dp(16)));

    c.addView(body("Date", 15f, false), fullWidth(dp(4)));
    dateInput = makeInput("YYYY-MM-DD  (empty = today)");
    dateInput.setInputType(InputType.TYPE_CLASS_DATETIME);
    c.addView(dateInput, fullWidth(dp(14)));

    c.addView(body("Match start time", 15f, false), fullWidth(dp(4)));
    fromInput = makeInput("From  09:30");
    fromInput.setInputType(InputType.TYPE_CLASS_DATETIME);
    toInput = makeInput("To  15:30");
    toInput.setInputType(InputType.TYPE_CLASS_DATETIME);
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, WRAP, 1f);
    a.setMargins(0, 0, dp(6), 0);
    LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, WRAP, 1f);
    b.setMargins(dp(6), 0, 0, 0);
    row.addView(fromInput, a);
    row.addView(toInput, b);
    c.addView(row, fullWidth(dp(10)));

    TextView hint = body("Empty date = today, as Statarea shows it for your time zone. "
        + "Times are 24-hour. Empty = the whole day.", 13f, false);
    hint.setTextColor(GREEN_HINT);
    c.addView(hint, fullWidth(dp(14)));

    p1Status = new TextView(this);
    p1Status.setTextColor(RED);
    p1Status.setTextSize(15f);
    c.addView(p1Status, fullWidth(dp(10)));

    c.addView(makePill("Next", v -> onNext()), fullWidth(dp(10)));
    return c;
  }

  /** Next: checks the date and the times, then goes to Page 2, which reads the list. */
  private void onNext() {
    String d = dateInput.getText().toString().trim();
    if (!d.isEmpty() && !validDate(d)) {
      p1Status.setText("The date must look like 2026-11-20, or be left empty.");
      return;
    }
    int f = parseTime(fromInput.getText().toString(), 0);
    int t = parseTime(toInput.getText().toString(), 24 * 60 - 1);
    if (f == -2 || t == -2) {
      p1Status.setText("Times must look like 09:30 (24-hour), or be left empty.");
      return;
    }
    if (f > t) {
      p1Status.setText("From must not be later than To.");
      return;
    }
    p1Status.setText("");
    rangeDate = d;
    rangeFrom = f;
    rangeTo = t;
    goTo(2);
  }

  private static boolean validDate(String d) {
    Matcher m = DATE.matcher(d);
    if (!m.matches()) return false;
    int mo = Integer.parseInt(m.group(2));
    int da = Integer.parseInt(m.group(3));
    return mo >= 1 && mo <= 12 && da >= 1 && da <= 31;
  }

  /** "9:30" or "09.30" gives minutes since midnight. Empty gives the default, a bad time gives -2. */
  private static int parseTime(String s, int dflt) {
    String t = s == null ? "" : s.trim();
    if (t.isEmpty()) return dflt;
    Matcher m = TIME.matcher(t);
    if (!m.matches()) return -2;
    int h = Integer.parseInt(m.group(1));
    int mi = Integer.parseInt(m.group(2));
    if (h > 23 || mi > 59) return -2;
    return h * 60 + mi;
  }

  private static String hhmm(int mins) {
    return String.format(Locale.US, "%02d:%02d", mins / 60, mins % 60);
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

  /** The browser sits small and dimmed while a page loads or a scrap runs. */
  private void showBrowser() {
    webView.setVisibility(View.VISIBLE);
    webView.setAlpha(0.35f);
    android.view.ViewGroup.LayoutParams lp = webView.getLayoutParams();
    if (lp != null && lp.height != dp(160)) {
      lp.height = dp(160);
      webView.setLayoutParams(lp);
    }
  }

  /** Shows a message in the status line and in the log. */
  private void status(final String msg) {
    ui.post(() -> statusView.setText(msg));
    log(msg);
  }

  /** The step of the page being scrapped and how far along it is. Shows only while scrapping. */
  private void showStep(String name, int pct) {
    progressPanel.setVisibility(View.VISIBLE);
    pageName.setText(name);
    pagePct.setText(pct + "%");
    setBar(pageBar, pct);
  }

  private void updateCounter(int done, int total) {
    counterBox.setVisibility(View.VISIBLE);
    int pct = total <= 0 ? 0 : Math.min(100, done * 100 / total);
    counterText.setText("Matches " + done + " / " + total);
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

  private void setScrapAllEnabled(boolean on) {
    scrapAllBtn.setEnabled(on);
    scrapAllBtn.setAlpha(on ? 1f : 0.4f);
  }

  // ---------------------------------------------------------------- page 2: the list of matches

  /** Page 2 opens: read the list for the date and time range from Page 1. */
  private void enterPage2() {
    if (skipList) {
      skipList = false;
      return;
    }
    if (busy) return;
    startListing();
  }

  private void startListing() {
    final int token = ++opToken;
    busy = true;
    scraping = false;
    listReady = false;
    queue.clear();
    dropped.clear();
    outsideRange = 0;
    setScrapAllEnabled(false);
    scrapLinkBtn.setEnabled(false);
    listView.setText("");
    resetPanels();
    final String url = rangeDate.isEmpty() ? START_URL : String.format(Locale.US, DATE_URL, rangeDate);
    status("Opening Statarea" + (rangeDate.isEmpty() ? " (today)" : " for " + rangeDate)
        + ". Time range " + hhmm(rangeFrom) + " to " + hhmm(rangeTo) + ".");
    showBrowser();
    blocked.set(0);
    loadError = false;
    webView.loadUrl(url);
    final Poll p = new Poll(token);
    ui.postDelayed(() -> pollList(p, url), 1500);
  }

  /** Waits until the match list is on the page and has stopped changing; clicks "start time" once. */
  private void pollList(final Poll p, final String url) {
    if (p.token != opToken) return;
    webView.evaluateJavascript(READY_LIST_JS, v -> {
      if (p.token != opToken) return;
      JSONObject o = parseOrEmpty(unquote(v));
      int rows = o.optInt("rows");
      boolean sorted = o.optBoolean("sorted");
      int len = o.optInt("len");
      boolean complete = "complete".equals(o.optString("rs"));
      if (o.optBoolean("cookie")) webView.evaluateJavascript(COOKIE_JS, null);
      p.stable = (complete && rows > 0 && len == p.lastHash) ? p.stable + 1 : 0;
      p.lastHash = len;
      p.tries++;
      // the text of a busy page can keep changing (ads); after 15 s the rows are enough
      if (complete && rows > 0 && p.tries >= 30 && p.stable < 3) p.stable = 3;
      if (p.stable >= 3) {
        if (sorted) {
          readList(p);
          return;
        }
        if (!p.clicked) {
          p.clicked = true;
          p.stable = 0;
          p.lastHash = -1;
          webView.evaluateJavascript(CLICK_SORT_JS, r -> {
            String res = unquote(r);
            log("   sort: " + ("clicked".equals(res) ? "clicked \"start time\"" : res));
          });
          ui.postDelayed(() -> pollList(p, url), 800);
          return;
        }
        // clicked, and the page has not changed to the start-time view yet: give it 20 s
        if (++p.waitSorted > 40) {
          log("   the \"start time\" view did not open; the times are read from the rows");
          readList(p);
          return;
        }
      }
      if (loadError || p.tries > 120) {
        if (p.attempt + 1 < MAX_ATTEMPTS) {
          p.attempt++;
          p.tries = 0;
          p.stable = 0;
          p.lastHash = -1;
          p.clicked = false;
          p.waitSorted = 0;
          loadError = false;
          log("   the page did not load, opening it again (try " + (p.attempt + 1) + ")");
          webView.loadUrl(url);
          ui.postDelayed(() -> pollList(p, url), 3000);
        } else {
          busy = false;
          scrapLinkBtn.setEnabled(true);
          status("The match list did not load. Check the signal, tap Home, then Next to try again.");
        }
        return;
      }
      ui.postDelayed(() -> pollList(p, url), 500);
    });
  }

  /** Reads the rows, keeps the ones in the time range, drops cups and the rest. */
  private void readList(final Poll p) {
    webView.evaluateJavascript(LIST_JS, v -> {
      if (p.token != opToken) return;
      JSONObject o = parseOrEmpty(unquote(v));
      JSONArray rows = o.optJSONArray("rows");
      if (rows == null || rows.length() == 0) {
        busy = false;
        scrapLinkBtn.setEnabled(true);
        status("No matches were found on the page. Tap Home, then Next to try again.");
        return;
      }
      listDate = o.optString("date");
      listTz = o.optString("tz");
      for (int i = 0; i < rows.length(); i++) {
        JSONObject r = rows.optJSONObject(i);
        if (r == null) continue;
        int mins = r.optInt("mins", -1);
        if (mins < 0 || mins < rangeFrom || mins > rangeTo) {
          outsideRange++;
          continue;
        }
        String kind = r.optString("kind");
        Item it = new Item();
        it.url = r.optString("url");
        it.id = r.optString("id");
        it.home = r.optString("home");
        it.away = r.optString("away");
        it.comp = r.optString("comp");
        it.date = r.optString("date");
        it.time = r.optString("time");
        it.mins = mins;
        it.kind = kind;
        if (("league".equals(kind) || "uefa".equals(kind)) && !it.url.isEmpty()) {
          queue.add(it);
        } else {
          dropped.add(new String[] {it.time, it.home, it.away, it.comp, reasonOf(kind)});
        }
      }
      Collections.sort(queue, new Comparator<Item>() {
        @Override
        public int compare(Item a, Item b) {
          return a.mins - b.mins;
        }
      });
      showList();
      busy = false;
      listReady = !queue.isEmpty();
      setScrapAllEnabled(listReady);
      scrapLinkBtn.setEnabled(true);
      log("Ad and image requests cut: " + blocked.get());
      if (queue.isEmpty()) {
        status("No match to scrap between " + hhmm(rangeFrom) + " and " + hhmm(rangeTo)
            + (listDate.isEmpty() ? "" : " on " + listDate) + ". Tap Home to change the time.");
      } else {
        status("List ready \u2713  " + queue.size() + " match" + (queue.size() == 1 ? "" : "es")
            + " to scrap. Tap Scrap all.");
      }
    });
  }

  private static String reasonOf(String kind) {
    switch (kind) {
      case "cup":
        return "cup";
      case "friendly":
        return "friendly";
      case "country":
        return "country match";
      case "nonuefa":
        return "non-UEFA Champions League";
      case "uefa":
        return "UEFA match (this match is not UEFA)";
      default:
        return kind;
    }
  }

  private void showList() {
    StringBuilder sb = new StringBuilder();
    sb.append("Date ").append(listDate.isEmpty() ? "?" : listDate);
    if (!listTz.isEmpty()) sb.append("  (").append(listTz).append(")");
    sb.append("\nTime ").append(hhmm(rangeFrom)).append(" to ").append(hhmm(rangeTo)).append('\n');
    sb.append(queue.size()).append(" to scrap");
    if (!dropped.isEmpty()) sb.append(", ").append(dropped.size()).append(" dropped");
    sb.append(", ").append(outsideRange).append(" outside the time range\n");
    sb.append("\n");
    for (Item it : queue) {
      sb.append(it.time).append("  ").append(it.home).append(" v ").append(it.away)
          .append("  \u00b7 ").append(it.comp).append('\n');
    }
    if (!dropped.isEmpty()) {
      sb.append("\nDropped\n");
      for (String[] d : dropped) {
        sb.append(d[0]).append("  ").append(d[1]).append(" v ").append(d[2])
            .append("  \u00b7 ").append(d[3]).append("  [").append(d[4]).append("]\n");
      }
    }
    listView.setText(sb.toString());
  }

  // ---------------------------------------------------------------- the scrap

  private void startScrapAll() {
    if (busy) {
      status("Something is running. Tap Stop first.");
      return;
    }
    if (queue.isEmpty()) {
      status("The list is empty. Tap Home and set another time.");
      return;
    }
    singleMode = false;
    work.clear();
    work.addAll(queue);
    beginScrap();
    status("Scrap started: " + work.size() + " matches. Keep the app open until it says done.");
    scrapNext(opToken);
  }

  private void startScrapLink() {
    if (busy) {
      status("Something is running. Tap Stop first.");
      return;
    }
    Item it = itemFromLink(linkInput.getText().toString());
    if (it == null) {
      status("Paste a Statarea match link: it has statarea.com/compare/teams/ in it.");
      return;
    }
    singleMode = true;
    work.clear();
    work.add(it);
    beginScrap();
    status("Scrap started for " + it.home + " v " + it.away + ".");
    scrapNext(opToken);
  }

  /** Common start of a scrap: state, buttons, screen. */
  private void beginScrap() {
    opToken++;
    busy = true;
    scraping = true;
    queueIndex = 0;
    prevKey = "";
    results = new JSONArray();
    notes.clear();
    failCount = 0;
    h2hFullCount = 0;
    tableMissing = 0;
    blocked.set(0);
    badge.setVisibility(View.GONE);
    resetPanels();
    scrapAllBtn.setText("Stop");
    scrapAllBtn.setEnabled(true);
    scrapAllBtn.setAlpha(1f);
    scrapLinkBtn.setEnabled(false);
    showBrowser();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    updateCounter(0, work.size());
  }

  private void stopScrap() {
    if (!scraping) return;
    status("Stopped by you. Saving what was collected so far.");
    finishScrap(false);
  }

  /** Walks the queue one match at a time. */
  private void scrapNext(final int token) {
    if (!scraping || token != opToken) return;
    if (queueIndex >= work.size()) {
      finishScrap(true);
      return;
    }
    final Item it = work.get(queueIndex);
    matchLabel.setText((singleMode ? "" : "Match " + (queueIndex + 1) + " / " + work.size() + "  \u00b7  ")
        + (it.time.isEmpty() ? "" : it.time + "  ") + it.home + " v " + it.away);
    showStep("Opening the page", 10);
    scrapOne(it, token, match -> {
      if (!scraping || token != opToken) return;
      results.put(match);
      prevKey = key(it.url);
      queueIndex++;
      updateCounter(queueIndex, work.size());
      // a short rest between pages, so the site is not hammered
      ui.postDelayed(() -> scrapNext(token), 700);
    });
  }

  /** Opens one compare page, waits until it is really there, reads it with one script. */
  private void scrapOne(final Item it, final int token, final ItemDone done) {
    final Poll p = new Poll(token);
    openCompare(it, p, done);
  }

  private void openCompare(final Item it, final Poll p, final ItemDone done) {
    if (!scraping || p.token != opToken) return;
    loadError = false;
    p.tries = 0;
    p.stable = 0;
    p.lastHash = -1;
    log("Opening " + shorten(it.url, 100) + (p.attempt > 0 ? "  (try " + (p.attempt + 1) + ")" : ""));
    webView.loadUrl(it.url);
    ui.postDelayed(() -> pollCompare(it, p, done), 1500);
  }

  private void pollCompare(final Item it, final Poll p, final ItemDone done) {
    if (!scraping || p.token != opToken) return;
    webView.evaluateJavascript(READY_COMPARE_JS, v -> {
      if (!scraping || p.token != opToken) return;
      JSONObject o = parseOrEmpty(unquote(v));
      String url = o.optString("url");
      // the right page: same address, or (after 12 s) another compare page than the one before it
      // (the site may spell the address another way), so a stale page is never read
      boolean right = sameCompare(url, it.url)
          || (p.tries >= 24 && url.contains("/compare/teams/") && !key(url).equals(prevKey));
      boolean complete = right && "complete".equals(o.optString("rs"));
      int h = o.optInt("h");
      if (right && o.optBoolean("cookie")) webView.evaluateJavascript(COOKIE_JS, null);
      p.stable = (complete && h == p.lastHash) ? p.stable + 1 : 0;
      p.lastHash = h;
      p.tries++;
      showStep("Waiting for the page", Math.min(70, 20 + p.stable * 15));
      // after 15 s the page is taken as it is, even if an ad keeps changing its text
      if (complete && p.tries >= 30 && p.stable < 3 && o.optInt("items") > 0) p.stable = 3;
      // the page has stopped changing; a team with no history has no match rows, so wait longer then
      if (p.stable >= 3 && (o.optInt("items") > 0 || p.tries >= 14)) {
        readCompare(it, p, done);
        return;
      }
      if (loadError || p.tries > 70) {
        retryOrFail(it, p, done, loadError ? "the page gave an error" : "the page did not load in time");
        return;
      }
      ui.postDelayed(() -> pollCompare(it, p, done), 500);
    });
  }

  private void retryOrFail(final Item it, final Poll p, final ItemDone done, String why) {
    if (p.attempt + 1 < MAX_ATTEMPTS) {
      p.attempt++;
      log("   " + why + ", opening it again in 3 s");
      ui.postDelayed(() -> openCompare(it, p, done), 3000);
    } else {
      failCount++;
      notes.add(it.home + " v " + it.away + ": not scrapped (" + why + ")");
      done.run(failEntry(it, why));
    }
  }

  private void readCompare(final Item it, final Poll p, final ItemDone done) {
    showStep("Reading the page", 85);
    String pre = "window.__SA_COMP=" + JSONObject.quote(it.comp)
        + ";window.__SA_DATE=" + JSONObject.quote(it.date) + ";";
    webView.evaluateJavascript(pre + COMPARE_JS, v -> {
      if (!scraping || p.token != opToken) return;
      JSONObject c = parseOrEmpty(unquote(v));
      if (c.length() == 0 || c.has("err")) {
        retryOrFail(it, p, done, "the page could not be read" + (c.has("err") ? ": " + c.optString("err") : ""));
        return;
      }
      showStep("Done", 100);
      done.run(buildMatch(c, it));
    });
  }

  /** The record of a page that could not be scrapped. */
  private JSONObject failEntry(Item it, String why) {
    JSONObject m = new JSONObject();
    JSONObject match = new JSONObject();
    jput(match, "home", it.home);
    jput(match, "away", it.away);
    jput(match, "competition", it.comp);
    jput(match, "date", it.date);
    jput(match, "time", it.time);
    jput(match, "url", it.url);
    jput(m, "match", match);
    jput(m, "error", why);
    return m;
  }

  /** Builds one match of the file from what the compare script read. */
  private JSONObject buildMatch(JSONObject c, Item it) {
    JSONObject m = new JSONObject();
    JSONObject home = c.optJSONObject("home");
    JSONObject away = c.optJSONObject("away");
    JSONObject main = c.optJSONObject("main");
    String homeName = home != null ? home.optString("name") : it.home;
    String awayName = away != null ? away.optString("name") : it.away;
    String label = homeName + " v " + awayName;

    JSONObject match = new JSONObject();
    jput(match, "home", homeName);
    jput(match, "away", awayName);
    jput(match, "home_country", home != null ? home.optString("country") : "");
    jput(match, "away_country", away != null ? away.optString("country") : "");
    String comp = main != null && !main.optString("competition").isEmpty()
        ? main.optString("competition") : it.comp;
    jput(match, "competition", comp);
    String start = main != null ? main.optString("start") : "";
    jput(match, "date", !it.date.isEmpty() ? it.date
        : (main != null ? main.optString("date") : ""));
    jput(match, "time", !it.time.isEmpty() ? it.time
        : (start.length() >= 16 ? start.substring(11, 16) : ""));
    jput(match, "kind", main != null ? main.optString("kind") : "");
    jput(match, "url", it.url);
    if (!it.id.isEmpty()) jput(match, "statarea_id", it.id);
    jput(m, "match", match);

    // head-to-head: the 2 latest with full data
    JSONObject h2h = c.optJSONObject("h2h");
    if (h2h == null) h2h = new JSONObject();
    JSONArray hm = h2h.optJSONArray("matches");
    int h2hN = hm == null ? 0 : hm.length();
    jput(m, "h2h", h2h);
    if (h2hN >= 2) h2hFullCount++;
    else notes.add(label + ": head-to-head " + h2hN + " of 2 (" + h2h.optInt("on_page") + " on the page"
        + droppedText(h2h.optJSONObject("dropped")) + notFullText(h2h.optInt("not_full")) + ")");

    // the last 10 of each team: the first block is the home team
    JSONArray last = c.optJSONArray("last");
    JSONObject homeLast = null;
    JSONObject awayLast = null;
    if (last != null) {
      for (int i = 0; i < last.length(); i++) {
        JSONObject t = last.optJSONObject(i);
        if (t == null) continue;
        String tn = t.optString("team");
        if (homeLast == null && tn.equalsIgnoreCase(homeName)) homeLast = t;
        else if (awayLast == null && tn.equalsIgnoreCase(awayName)) awayLast = t;
      }
      if (homeLast == null && last.length() > 0) homeLast = last.optJSONObject(0);
      if (awayLast == null && last.length() > 1) awayLast = last.optJSONObject(last.length() - 1);
    }
    jput(m, "home_last", homeLast != null ? homeLast : new JSONObject());
    jput(m, "away_last", awayLast != null ? awayLast : new JSONObject());
    lastNote(label, homeName, homeLast);
    lastNote(label, awayName, awayLast);

    // the league table
    JSONArray st = c.optJSONArray("standings");
    if (st == null) st = new JSONArray();
    jput(m, "standings", st);
    if (st.length() == 0) {
      tableMissing++;
      notes.add(label + ": no league table on the page");
    }
    return m;
  }

  private void lastNote(String label, String team, JSONObject t) {
    if (t == null) {
      notes.add(label + ": no match list for " + team);
      return;
    }
    int kept = t.optInt("kept");
    if (kept < 10) {
      notes.add(label + ": " + team + " " + kept + " league match" + (kept == 1 ? "" : "es")
          + " of " + t.optInt("on_page") + " on the page" + droppedText(t.optJSONObject("dropped")));
    }
  }

  private static String droppedText(JSONObject d) {
    if (d == null || d.length() == 0) return "";
    StringBuilder sb = new StringBuilder(", dropped ");
    boolean first = true;
    Iterator<String> keys = d.keys();
    while (keys.hasNext()) {
      String k = keys.next();
      if (!first) sb.append(", ");
      sb.append(d.optInt(k)).append(' ').append(reasonOf(k));
      first = false;
    }
    return sb.toString();
  }

  private static String notFullText(int n) {
    return n > 0 ? ", " + n + " without full data" : "";
  }

  /** Ends a scrap: builds the file, saves it to Downloads, shows the marks. */
  private void finishScrap(boolean notify) {
    if (!scraping) return;
    scraping = false;
    busy = false;
    opToken++;                       // any page still being read is ignored
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    scrapAllBtn.setText("Scrap all");
    setScrapAllEnabled(listReady);
    scrapLinkBtn.setEnabled(true);
    progressPanel.setVisibility(View.GONE);
    log("Ad and image requests cut: " + blocked.get());

    int total = results.length();
    JSONObject out = new JSONObject();
    jput(out, "exported_at", isoNow());
    jput(out, "source", "statarea.com");
    jput(out, "app", APP_NAME);
    jput(out, "mode", singleMode ? "single" : "range");
    if (!singleMode) {
      jput(out, "date", listDate);
      jput(out, "time_zone", listTz);
      jput(out, "time_from", hhmm(rangeFrom));
      jput(out, "time_to", hhmm(rangeTo));
      jput(out, "matches_in_range", queue.size());
      JSONArray dr = new JSONArray();
      for (String[] d : dropped) {
        JSONObject o = new JSONObject();
        jput(o, "time", d[0]);
        jput(o, "home", d[1]);
        jput(o, "away", d[2]);
        jput(o, "competition", d[3]);
        jput(o, "reason", d[4]);
        dr.put(o);
      }
      jput(out, "dropped_from_list", dr);
    }
    jput(out, "total_matches", total);
    jput(out, "matches", results);

    String json;
    try {
      json = out.toString(1);
    } catch (JSONException e) {
      json = out.toString();
    }
    lastJson = json;
    long now = System.currentTimeMillis() / 1000;
    if (singleMode && !work.isEmpty()) {
      Item it = work.get(0);
      lastName = "statarea_" + safe(it.home) + "_vs_" + safe(it.away) + "_" + now + ".json";
    } else {
      lastName = "statarea_" + (listDate.isEmpty() ? "today" : listDate) + "_"
          + hhmm(rangeFrom).replace(":", "") + "-" + hhmm(rangeTo).replace(":", "") + "_" + now + ".json";
    }
    lastSavedUri = null;
    saveToDownloads(lastName, json);
    badge.setVisibility(View.VISIBLE);

    int planned = work.size();
    StringBuilder mk = new StringBuilder();
    mk.append(String.format(Locale.US, "%-13s %d / %d", "Scrapped", total - failCount, planned)).append('\n');
    mk.append(String.format(Locale.US, "%-13s %d of %d have 2", "H2H", h2hFullCount, total)).append('\n');
    mk.append(String.format(Locale.US, "%-13s %d of %d found", "League table", total - failCount - tableMissing, total)).append('\n');
    mk.append(String.format(Locale.US, "%-13s %d", "Failed pages", failCount));
    marksView.setText(mk.toString());
    StringBuilder nt = new StringBuilder();
    if (notes.isEmpty()) {
      nt.append("Notes: none");
    } else {
      nt.append("Notes\n");
      int shown = 0;
      for (String n : notes) {
        if (shown++ >= 40) {
          nt.append("... and ").append(notes.size() - 40).append(" more (see the file)\n");
          break;
        }
        nt.append(n).append('\n');
      }
    }
    notesView.setText(nt.toString());
    resultPanel.setVisibility(View.VISIBLE);

    String summary = (total - failCount) + " of " + planned + " matches scrapped";
    status("Done: " + summary + "."
        + (lastSavedUri != null ? " Saved to Downloads: " + lastName : ""));
    if (notify) notifyDone("Scrap finished", summary + ". Tap to open Downloads.");
  }

  private static String isoNow() {
    SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
    f.setTimeZone(TimeZone.getTimeZone("UTC"));
    return f.format(new Date());
  }

  private static String safe(String s) {
    String t = s == null ? "" : s.replaceAll("[^A-Za-z0-9]+", "_");
    t = t.replaceAll("^_+|_+$", "");
    return t.isEmpty() ? "match" : (t.length() > 30 ? t.substring(0, 30) : t);
  }

  // ---------------------------------------------------------------- links

  /** A Statarea compare link from the link space. Null if the text has none. */
  private Item itemFromLink(String text) {
    Matcher m = LINK.matcher(text == null ? "" : text);
    if (!m.find()) return null;
    String url = m.group();
    if (!url.contains("statarea.com/compare/teams/")) return null;
    Item it = new Item();
    it.url = url;
    Matcher pm = PAIR.matcher(url);
    if (pm.find()) {
      it.home = teamOfSegment(pm.group(1));
      it.away = teamOfSegment(pm.group(2));
    }
    return it;
  }

  /** "Sanat+Naft%20(Iran)" gives "Sanat Naft". */
  private static String teamOfSegment(String seg) {
    String s = decode(seg).trim();
    int i = s.lastIndexOf(" (");
    return i > 0 ? s.substring(0, i).trim() : s;
  }

  private static String decode(String s) {
    try {
      return URLDecoder.decode(s, "UTF-8");
    } catch (Exception e) {
      return s;
    }
  }

  /** True when the two addresses are the same compare page (case, + and %20 do not matter). */
  private static boolean sameCompare(String a, String b) {
    return key(a).length() > 0 && key(a).equals(key(b));
  }

  private static String key(String url) {
    if (url == null) return "";
    int i = url.indexOf("/compare/teams/");
    if (i < 0) return "";
    String s = url.substring(i + "/compare/teams/".length());
    int q = s.indexOf('?');
    if (q >= 0) s = s.substring(0, q);
    q = s.indexOf('#');
    if (q >= 0) s = s.substring(0, q);
    while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
    return decode(s).toLowerCase(Locale.US).trim();
  }

  // ---------------------------------------------------------------- Download

  /**
   * Download: the file is saved to Downloads as soon as the scrap ends, so this only
   * confirms it (or saves it again if that first save failed). No share sheet.
   */
  private void downloadFile() {
    if (lastJson.isEmpty()) {
      status("Nothing to download yet. Tap Scrap all first.");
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

  // ---------------------------------------------------------------- helpers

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
// END OF FILE StatareaActivity.java (Statarea v1.0)
