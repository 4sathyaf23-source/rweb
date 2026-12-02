package com.rweb.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.speech.RecognizerIntent
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.Log
import android.util.Xml
import android.view.Gravity
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : ComponentActivity() {

    private class Tab(val web: WebView, val priv: Boolean = false) {
        var title = "New tab"
        @Volatile var url = ""
        var desktop = false
        var loading = false
        var lastHistoryUrl = ""
        var pendingUrl: String? = null
        val blocked = AtomicInteger(0)
        var readerUrl: String? = null
        // page address that already showed the "Reading mode available" prompt, so it is offered once per page
        var readerOfferedFor: String? = null
        var httpFallback: String? = null
        // set while the tab runs the desktop identity only because the current site needs it (WhatsApp Web, Google Lens)
        var autoDesktopSite: String? = null
    }

    // Obsidian, Graphite, Royal Blue & Sky Blue palette
    private val BG = Color.parseColor("#090A0F")       // pitch-dark obsidian canvas
    private val BAR = Color.parseColor("#131622")      // elevated graphite cards, bars, pills
    private val ROYAL = Color.parseColor("#2563EB")    // deeper royal blue for solid buttons & CTAs
    private val SKY = Color.parseColor("#38BDF8")      // brighter sky blue for highlights, focus rings & indicators
    private val INK = Color.parseColor("#F3F4F6")      // crisp off-white primary text
    private val MUTE = Color.parseColor("#9CA3AF")     // cool slate-grey secondary text
    private val PRIV = Color.parseColor("#0F172A")     // deep midnight-navy for private tabs

    private val tabs = mutableListOf<Tab>()
    private var cur = -1
    private lateinit var address: EditText
    private lateinit var pillBox: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var content: FrameLayout
    private lateinit var tabBtn: TextView
    private lateinit var reloadBtn: ImageView
    private lateinit var lockIcon: ImageView
    private lateinit var suggestBox: LinearLayout
    private lateinit var islandWrap: FrameLayout
    private lateinit var floatMenu: ImageView
    private var barsHidden = false
    private lateinit var bottomBg: GradientDrawable
    private lateinit var prefs: SharedPreferences
    private lateinit var mobileUa: String
    private lateinit var desktopUa: String
    private lateinit var topBar: LinearLayout
    private lateinit var root: LinearLayout
    private lateinit var statusSpacer: View
    private lateinit var navSpacer: View
    private lateinit var fullscreenHolder: FrameLayout
    private var lastPrivUi: Boolean? = null
    @Volatile private var adBlockOn = true
    @Volatile private var pausedHosts: Set<String> = emptySet()
    private var pendingMedia: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var newsHtml: String? = null
    private var newsTime = 0L
    private var newsLoading = false
    private var newsItems: List<Triple<String, String, String>>? = null
    private var newsName = ""
    private var vidHtml: String? = null
    private var vidTime = 0L
    private var vidLoading = false
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCb: GeolocationPermissions.Callback? = null

    private val suggestGeneration = AtomicInteger(0)
    private var liveSuggestContainer: LinearLayout? = null
    private var shownRecents: Set<String> = emptySet()
    private var suggestDebounceRunnable: Runnable? = null

    // Cards built per section, and how many are visible under "All". The rest only appear when a sub-category
    // matches them, so a category has plenty to show without making the start page endless.
    private val NEWS_RENDER = 90
    private val NEWS_INITIAL = 12
    private val VIDEO_RENDER = 60
    private val VIDEO_INITIAL = 10
    private val POOL_SIZE = 200

    private val linkTitles = ConcurrentHashMap<String, String>()

    private val refreshHandler = Handler(Looper.getMainLooper())
    private val refreshIntervalMs = 15 * 60 * 1000L

    private val feedRefreshRunnable = object : Runnable {
        override fun run() {
            refreshVideos()
            refreshNews()
            refreshHandler.postDelayed(this, refreshIntervalMs)
        }
    }

    private val io = Executors.newSingleThreadExecutor()

    private fun runIo(task: () -> Unit) {
        try {
            io.execute {
                try {
                    task()
                } catch (e: Exception) {
                }
            }
        } catch (e: RejectedExecutionException) {
        }
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val results = WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data)
        fileCallback?.onReceiveValue(results)
        fileCallback = null
    }

    private val voicePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            val spoken = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) searchFor(spoken)
        }
    }

    private enum class DriveAction { BACKUP, RESTORE }
    private var pendingDriveAction: DriveAction? = null

    private val driveConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val action = pendingDriveAction
        pendingDriveAction = null
        val token = DriveBackup.accessTokenFromIntent(this, r.data)
        if (action != null) {
            if (token != null) runDriveAction(action, token) else toast("Google Drive access was not granted")
        }
    }

    private val qrPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            val text = r.data?.getStringExtra("SCAN_RESULT")?.trim()
            if (!text.isNullOrEmpty()) {
                if (isHttp(text)) currentOrNull()?.let { navigate(it, text) } else copyText(text)
            }
        }
    }

    private val cameraShot = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val photo = cameraUri
        if (ok && photo != null) {
            fileCallback?.onReceiveValue(arrayOf(photo))
        } else {
            fileCallback?.onReceiveValue(null)
            if (photo != null) {
                try {
                    contentResolver.delete(photo, null, null)
                } catch (e: Exception) {
                }
            }
        }
        fileCallback = null
        cameraUri = null
    }

    private val cameraPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCamera()
        } else {
            cancelFileChooser()
            toast("Camera permission is needed to take a photo")
        }
    }

    private val mediaPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pendingMedia?.let { finishMedia(it) }
        pendingMedia = null
    }

    private val geoPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val cb = pendingGeoCb
        val o = pendingGeoOrigin
        if (cb != null && o != null) {
            cb.invoke(o, has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION), false)
        }
        pendingGeoCb = null
        pendingGeoOrigin = null
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val handler = Handler(Looper.getMainLooper())
    private var readerOfferView: View? = null
    private var mediaPlaying = false
    private var inBackground = false
    private var serviceOn = false
    private val mediaPoll = object : Runnable {
        override fun run() {
            checkMedia()
            handler.postDelayed(this, 3000)
        }
    }

    private val topNewsFeeds = listOf(
        Pair("BBC News", "https://feeds.bbci.co.uk/news/rss.xml"),
        Pair("CNN Top Stories", "https://rss.cnn.com/rss/edition.rss"),
        Pair("New York Times", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml"),
        Pair("The Guardian", "https://www.theguardian.com/world/rss"),
        Pair("Al Jazeera", "https://www.aljazeera.com/xml/rss/all.xml"),
        Pair("Times of India", "https://timesofindia.indiatimes.com/rssfeedstopstories.cms"),
        Pair("The Hindu", "https://www.thehindu.com/news/national/feeder/default.rss"),
        Pair("NPR", "https://feeds.npr.org/1001/rss.xml"),
        Pair("BBC Technology", "https://feeds.bbci.co.uk/news/technology/rss.xml"),
        Pair("BBC Business", "https://feeds.bbci.co.uk/news/business/rss.xml"),
        Pair("BBC Science", "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml"),
        Pair("BBC Health", "https://feeds.bbci.co.uk/news/health/rss.xml"),
        Pair("BBC Entertainment", "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml"),
        Pair("BBC Sport", "https://feeds.bbci.co.uk/sport/rss.xml"),
        Pair("BBC Politics", "https://feeds.bbci.co.uk/news/politics/rss.xml"),
        Pair("BBC World", "https://feeds.bbci.co.uk/news/world/rss.xml")
    )

    private val topVideoFeeds = listOf(
        Pair("BBC News", "https://www.youtube.com/feeds/videos.xml?channel_id=UC16niRr50-MSBwiO3YDb3RA"),
        Pair("CNN", "https://www.youtube.com/feeds/videos.xml?channel_id=UCupvZG-5ko_eiXAupbDfxWw"),
        Pair("Al Jazeera English", "https://www.youtube.com/feeds/videos.xml?channel_id=UCNye-wNBqNL5ZzHSJj3l8Bg"),
        Pair("NBC News", "https://www.youtube.com/feeds/videos.xml?channel_id=UCeY0bbntWzzVIaj2z3QigXg"),
        Pair("NASA", "https://www.youtube.com/feeds/videos.xml?channel_id=UCLA_DiR1FfKNvjuUpBHmylQ"),
        Pair("ESPN", "https://www.youtube.com/feeds/videos.xml?channel_id=UCiWLfSweyRNmLpgEHekhoAg"),
        Pair("The Verge", "https://www.youtube.com/feeds/videos.xml?channel_id=UCddiUEpeqJcYeBxX1IVBKvQ"),
        Pair("TechCrunch", "https://www.youtube.com/feeds/videos.xml?channel_id=UCCjyq_K1Xwfg8Lndy7lKMpA"),
        Pair("CNBC", "https://www.youtube.com/feeds/videos.xml?channel_id=UCvJJ_dzjViJCoLf5uKUTwoA")
    )

    private val topSites = listOf(
        Pair("YouTube", "https://www.youtube.com"),
        Pair("Google", "https://www.google.com"),
        Pair("Facebook", "https://www.facebook.com"),
        Pair("Instagram", "https://www.instagram.com"),
        Pair("WhatsApp", "https://web.whatsapp.com"),
        Pair("Gmail", "https://mail.google.com"),
        Pair("X", "https://x.com"),
        Pair("Wikipedia", "https://www.wikipedia.org"),
        Pair("Amazon", "https://www.amazon.com"),
        Pair("Flipkart", "https://www.flipkart.com"),
        Pair("ChatGPT", "https://chatgpt.com"),
        Pair("Netflix", "https://www.netflix.com"),
        Pair("LinkedIn", "https://www.linkedin.com"),
        Pair("Reddit", "https://www.reddit.com"),
        Pair("Maps", "https://maps.google.com"),
        Pair("Translate", "https://translate.google.com"),
        Pair("Weather", "https://weather.com"),
        Pair("Spotify", "https://open.spotify.com"),
        Pair("Telegram", "https://web.telegram.org"),
        Pair("Pinterest", "https://www.pinterest.com"),
        Pair("Snapchat", "https://www.snapchat.com"),
        Pair("Quora", "https://www.quora.com"),
        Pair("GitHub", "https://github.com"),
        Pair("Stack Overflow", "https://stackoverflow.com"),
        Pair("Yahoo", "https://www.yahoo.com"),
        Pair("Bing", "https://www.bing.com"),
        Pair("Microsoft", "https://www.microsoft.com"),
        Pair("Apple", "https://www.apple.com"),
        Pair("eBay", "https://www.ebay.com"),
        Pair("Twitch", "https://www.twitch.tv")
    )

    private val baseEngines = listOf(
        Pair("Google", "https://www.google.com/search?q="),
        Pair("DuckDuckGo", "https://duckduckgo.com/?q="),
        Pair("Bing", "https://www.bing.com/search?q=")
    )

    companion object {
        @Volatile private var crashLoggerInstalled = false

        private fun appendCrashHistoryTo(dir: File, entry: String) {
            try {
                val f = File(dir, "crash_history.log")
                val prev = if (f.exists()) f.readText() else ""
                val combined = ("--- " + System.currentTimeMillis() + " ---\n" + entry + "\n\n" + prev).take(60000)
                f.writeText(combined)
            } catch (_: Exception) {
            }
        }

        const val PRIVATE_PROFILE = "rwebprivate"
        const val DESKTOP_UA_FALLBACK = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        const val VIDEO_SHAPE_JS = "(function(){var a=document.querySelectorAll('video');var p=null;for(var i=0;i<a.length;i++){if(!a[i].paused&&a[i].videoWidth){p=a[i];break}}if(!p&&a.length)p=a[0];return p&&p.videoWidth?p.videoWidth+'x'+p.videoHeight:''})()"
        const val AUDIO_JS = "(function(){var m=document.querySelectorAll('audio,video');for(var i=0;i<m.length;i++){var e=m[i];if(!e.paused&&!e.ended&&e.readyState>2&&!e.muted&&e.volume>0)return true}return false})()"

        // Crisp high-contrast lowercase "b" badge (for beearo) in Royal Blue & Sky Blue
        const val LOGO_SVG = """<svg viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="11" fill="var(--royal)" stroke="var(--sky)" stroke-width="1.4"/><g transform="translate(24 0) scale(-1 1)"><path d="M15 5.2v13.6h-2.5v-1.5a4.6 4.6 0 1 1 0-10.6V5.2H15zm-2.5 4.3a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8z" fill="#FFFFFF"/></g></svg>"""

        // Obsidian & Graphite start page with Deeper Royal Blue (#2563EB) solid buttons and Brighter Sky Blue (#38BDF8) highlights/focus rings
        const val START_CSS = """
@font-face{font-family:'Poppins';font-style:normal;font-weight:700;src:url(data:font/woff;base64,d09GRgABAAAAAAiwAAwAAAAACvgABAEGAAAAAAAAAAAAAAAAAAAAAAAAAABHUE9TAAAIYAAAACAAAAAgRHZMdUdTVUIAAAiAAAAALgAAADAfSCdrT1MvMgAAAYwAAABKAAAAYFrsYGVjbWFwAAACOAAAACwAAAA0AAwAzWdseWYAAAKcAAAFeQAAB9TqYTsMaGVhZAAAARwAAAA2AAAANiK/Mw9oaGVhAAABVAAAACAAAAAkCEoC4WhtdHgAAAHYAAAAXwAAAGw+aQNybG9jYQAAAmQAAAA4AAAAOBzMHo1tYXhwAAABdAAAABgAAAAgACEALW5hbWUAAAgYAAAAMgAAADQCLAqfcG9zdAAACEwAAAATAAAAIP+4ADIAAQAAAAQBBrQ74SZfDzz1AAMD6AAAAADYpKnIAAAAAOc1RU//4f7tA+kDIQABAAcAAgAAAAAAAHicY2BkYGCR+reIIYVF+f9DBgbmlwxAERQgDQCAPAUzeJxjYGRgYJBm0GFgZQABRgY0AAAH6ABPeJxjYGHOZNrDwMrAwNTFFMHAwOANoRnjGIwY/YB8Bg4GOGBkQAKeIW7+DAsYEhmqWKT+LWJIYclnKoapYdJjOgikFBhYAP2hCwMAAHicY/zCwMC0nEEGiO2YYsG0DFMGgwxjBoMgmL2IwY5RnUGPUe3/Q6YsMNuORRmoFijOVAvVB1THuAZI6zEoME5jEAXKWTIVMXAyJzGwMPkwsDJV/P/P+IFBHgBHBxUJAHicY2BgYGJgYGAGYhEgyQimWRgUgDQLEIL4Vf//A8nE////LwDzGQBW4AbWAAAAJgBWAIYArgDeARABMAFwAZIBrwHVAewB+QItAk4CeQKpAt8C9wM2A1MDdgOIA6YDwAPWA+p4nH1VXXATVRS+925JWukU0jR/JW2abpsUmqZNNrv5g5A2vy0tqQXTPyoMgmnFqRWpA6NAbXHsqK12dJSBGYdBHyTLjE9UVBh5YvBNwAefUIeOQh1fnIqoZOO5m6S0yJhkb3Yn93znO9/9zglag+CFl8glxCAFKkGlaB1CKrPKjM06xm3FKqXaqsRLUin+RDqfvpZO43fTb6fT5FImTN7MSt9lsxLBknyDCDJm75MRIqByVI1QuSBwTq2O51Qsr1CwtRYLX2dhaxWaCi3nFHhj61jE368XRUO/PzzWis/GOC5GLzw6GW2xJjI3EtaW2FRya0d7MLitI4gAPwD4b5GFHD6i8FpNhYxt1bAqTqVdgY/xgC8y1kqz9BlEcSnmkuHjRNESnUwmp2LN1u1kQfrnjfaOYLBjG+BjmX8Q+BuW2bPLiG4uX4QxdrxnZEY7r2tr9nia23Tz2tnhnuMy7dF9wfZwuD24dyw62busx8IqPVT/o4d7sFIU9f3+yKN62K2YyRi7G1YJksPvBL56ZAI9lGatzLOMyOAuISeQ1UWzKEknIx0t8jcGDfNl7aPhnol4bGLHk8din21uavQrcXGlyy24+5xAvHcyGj62s8nmctpBExUIk2TWIzV8syp48xxAc06dxqLQaDic3CUGAi8fVJc4GnbhM9IefGZ2feoAnmNqbWvomRml32RPmFAjcJT9kD8yTisXXhCD8l11gF3gji1Hh149tfZc8WYbv9XQ588d6PmCNESgRrnZdbRjfF9N/ZZQwuoAgZKT0R8KGmEUABL0DNQ0uwYKkOWgN5wKMuI/DqV9DodPFCsHPMR1/AXpS9zsCQQ80nVwR7beRmuwQ+xfjBmtpd1RbpHrp85jdQCT8nqbbF6v7SmRDPPWBp5vsPK+zA0CQST7k3QP3Zcjdasj1XCBlFCnins2j5AcHgptNOpX4GS6U4NzWgM5jPKVpKCSJxAy5/zu5hg1fi8tiudu3llcXATCqdvSHWkxvxvdhd0MQmpgeVckCxkjPMu/MHeJC9X+R5GH0mhyZoWVGX0l7XU6vfICKu3ktz5jrNrnJ65jY1Qrwe8XpOuFb2KPshsFp923rLzrccpTeLw0XlC+z/2I8vaO+sa8v/eAd9ahDQCxwtPUQYLAuwp2WZza1nmip+dEZ9frPY5IyOFsa3UUg5WTU9EoGGIq+n48FIrHwqE4nSLSPZgiwuOmiMxtlQlJwXS+/sdOkRaL9CnjSTycItTx9+S6y6nCK6agarnraQKagaaAzo+MR/id0PlVO/jwoQg+y3pM1Z66Ok91tZfFI5Pt9ebgg2u4m90Un9xh32IyBZqa5DWnMT4JuUrlSjTL+mLlgLs5GBRFnOUvuCNShtiHqCtqQFEGat8k61loQZfFaid5cWHk5evXVRMd1eX7g21F55gWtoZ1ejZ3+/hUbORIyUdFjWx1DScEtvuxOxUudvYKVXWGCr2urMwU8rYk7MPJqlpdhV5fut4U8Tm6bDS7BpZxMk8dUQ9cLTxPpwmnAeJUbzzeOzQcDotjY3rj3Nxg6tbs9PTsjwYtRHqzf5P90FIVgPBwfkIL5I5JRfaLlf1CcK8AlnL6iD1zo7O+yft8O45K16mncDPNXwLHMwwoCsiv5hiW4bD3yPzVm1c/P4Nn5ZbFqAi6YzfcgaIYdtBNajV8mN0fXu4bvHRSTDx9Yfd2mgE/J31A7NKL+B3pJTxD8enAi0PsWtqhSlbNcDq5RacPDHxx8fIVWL+6cvo0rsKqU6ekX6RfIQb+QP8khyFGCQ+YhqjV5LB09uLE7a9fmyD2B99gI9kgfYyHAB+mPP4W9kIdbk5j5tUsb9bc+l1K3PkZp2dmprFhZhr9CxdM4TUAAAB4nGNgYGBikGNgZmBk4WRgZOBjYICymRg4gLwAhnyGAiDMZMhjKGZwAvJyGFIAP9cE1AAAeJxjYGYAg/9bGYwYsAAALMIB6gAAAQAAAAoAHAAeAAFERkxUAAgABAAAAAD//wAAAAAAAHicY2BkYGDgYtBh0GNgdnHzCWEQSUktM2KQA5KJDHIMLEBZhv//GeAAAKU8BvYAAA==) format('woff')}
:root{--bg:#F8FAFC;--fg:#0F172A;--mute:#64748B;--card:#FFFFFF;--fld:#EEF2F6;--royal:#2563EB;--sky:#0284C7;--sky-tint:rgba(2,132,199,.14);--acc-ink:#FFFFFF;--sh:0 6px 18px rgba(15,23,42,.08);--line:rgba(37,99,235,.16);--chip-bdr:rgba(15,23,42,.12)}
html.dark{--bg:#090A0F;--fg:#F3F4F6;--mute:#9CA3AF;--card:#131622;--fld:#131622;--royal:#2563EB;--sky:#38BDF8;--sky-tint:rgba(56,189,248,.14);--acc-ink:#FFFFFF;--sh:0 8px 24px rgba(0,0,0,.55),0 0 0 1px rgba(31,36,51,.9);--line:rgba(56,189,248,.22);--chip-bdr:#1F2433}
*{box-sizing:border-box}
body{margin:0 auto;padding:max(20px,4vh) 0 44px;max-width:560px;background:var(--bg);color:var(--fg);font-family:sans-serif}
.brand{display:flex;align-items:center;justify-content:center;gap:10px;margin-bottom:16px;white-space:nowrap}
.logo{display:flex;align-items:center;justify-content:center;width:44px;height:44px;border-radius:999px;background:var(--fld);border:1px solid var(--line);box-shadow:var(--sh);flex:0 0 auto;overflow:hidden}
.logo svg{width:34px;height:34px}
h1{color:var(--sky);font-family:'Poppins',sans-serif;font-weight:700;font-size:32px;margin:0;line-height:1;letter-spacing:-.01em}
.sf{margin:0 16px;position:relative}
input{width:100%;padding:15px 86px 15px 20px;border-radius:999px;border:1px solid var(--chip-bdr);background:var(--fld);color:var(--fg);font-size:16px;box-shadow:var(--sh);outline:none;transition:border-color .18s ease,box-shadow .18s ease}
input:focus{border-color:var(--sky);box-shadow:0 0 0 3px var(--sky-tint)}
.sugg-box{display:none;margin:8px 16px 0;background:var(--card);border:1px solid var(--sky);border-radius:18px;box-shadow:var(--sh);overflow:hidden}
.sugg-item{display:block;width:100%;text-align:left;background:transparent;border:0;border-bottom:1px solid var(--chip-bdr);color:var(--fg);padding:12px 16px;font-size:14px;cursor:pointer}
.sugg-item:last-child{border-bottom:0}
.sugg-item:active{background:var(--sky-tint)}
.sic{position:absolute;top:50%;transform:translateY(-50%);width:34px;height:34px;border-radius:999px;display:flex;align-items:center;justify-content:center;cursor:pointer}
.sic svg{width:18px;height:18px;display:block;color:var(--mute)}
.sic:active svg{color:var(--sky)}
.sic-cam{right:46px}
.sic-mic{right:8px}
.sic-eng{left:12px;width:22px;height:22px}
.sic-eng img{width:22px;height:22px;border-radius:999px}
.hrow,.vrow{display:flex;gap:14px;overflow-x:auto;padding:4px 16px 12px;-webkit-overflow-scrolling:touch;scroll-snap-type:x proximity;scrollbar-width:none}
.hrow::-webkit-scrollbar,.vrow::-webkit-scrollbar,.cchips::-webkit-scrollbar{display:none}
.mode-row{display:flex;gap:10px;margin:12px 16px 0}
.chip{flex:1;text-align:center;padding:9px 12px;border-radius:999px;border:1px solid var(--chip-bdr);background:var(--fld);color:var(--fg);font-size:13px;font-weight:500;box-shadow:var(--sh);white-space:nowrap;cursor:pointer}
.chip.on{background:var(--royal);border-color:var(--sky);color:var(--acc-ink);font-weight:600;box-shadow:0 6px 18px rgba(37,99,235,.4)}
.frow{display:flex;gap:10px;margin:12px 16px 0}
.fpill{flex:1;display:flex;align-items:center;justify-content:center;gap:8px;padding:12px 14px;border-radius:999px;border:1px solid var(--chip-bdr);background:var(--fld);color:var(--fg);font-size:14px;font-weight:600;box-shadow:var(--sh);text-decoration:none}
.fpill:active{border-color:var(--sky)}
.fpill svg{width:17px;height:17px;flex:0 0 auto;color:var(--sky)}
.sec{margin:18px 12px 0;padding:14px 0 6px;border-top:1px solid var(--line);border-radius:18px}
.s1,.s2,.s3,.s4,.s5{background:transparent}
.nh{display:flex;justify-content:space-between;align-items:center;font-size:12px;font-weight:600;color:var(--mute);text-transform:uppercase;letter-spacing:.08em;padding:0 16px 10px}
.nh a{color:var(--sky);text-decoration:none;text-transform:none;letter-spacing:0;margin-left:auto;font-weight:600}
summary.nh{list-style:none;cursor:pointer;margin:0}
summary.nh::-webkit-details-marker{display:none}
summary.nh::after{content:"\25BE";font-size:14px;margin-left:10px;color:var(--sky)}
details[open] summary.nh::after{content:"\25B4";margin-left:10px;color:var(--sky)}
.hint{padding:0 16px 8px;color:var(--mute);font-size:13px}
.tile{flex:0 0 84px;text-decoration:none;color:var(--fg);text-align:center;font-size:13px;scroll-snap-align:start}
.ic{position:relative;overflow:hidden;display:flex;align-items:center;justify-content:center;width:56px;height:56px;margin:0 auto 8px;border-radius:999px;background:var(--fld);border:1px solid var(--chip-bdr);color:var(--sky);font-size:22px;font-weight:700;box-shadow:var(--sh);transition:border-color .15s ease}
.tile:active .ic,.tile:hover .ic{border-color:var(--sky)}
.ic img{position:absolute;top:0;left:0;width:100%;height:100%;padding:12px;background:#F3F4F6;object-fit:contain}
.nm{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;padding:0 2px}
.rs{flex:0 0 auto;max-width:220px;padding:9px 16px;border-radius:999px;border:1px solid var(--chip-bdr);background:var(--card);box-shadow:var(--sh);color:var(--fg);font-size:13px;text-decoration:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;scroll-snap-align:start}
.rs:active{border-color:var(--sky)}
.vc{flex:0 0 236px;text-decoration:none;color:var(--fg);scroll-snap-align:start}
.vt{position:relative;width:236px;height:132px;border-radius:16px;border:1px solid var(--chip-bdr);overflow:hidden;background:var(--card);box-shadow:var(--sh)}
.vc:active .vt,.vc:hover .vt{border-color:var(--sky)}
.vt img{width:100%;height:100%;object-fit:cover;display:block}
.vp{position:absolute;left:50%;top:50%;width:44px;height:44px;margin:-22px 0 0 -22px;border-radius:999px;background:rgba(37,99,235,.88);border:1px solid var(--sky);display:flex;align-items:center;justify-content:center;font-size:0;line-height:0;overflow:hidden;box-shadow:0 4px 14px rgba(0,0,0,.45)}
.vp::after{content:"";display:block;width:0;height:0;margin-left:4px;border-style:solid;border-width:8px 0 8px 13px;border-color:transparent transparent transparent #fff}
.vn{font-size:14px;line-height:1.32;margin-top:8px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere;word-break:break-word}
.nw{flex:0 0 244px;display:block;background:var(--card);border:1px solid var(--chip-bdr);border-radius:16px;overflow:hidden;box-shadow:var(--sh);color:var(--fg);text-decoration:none;scroll-snap-align:start}
.nw:active,.nw:hover{border-color:var(--sky)}
.nw .ni{width:100%;height:132px;object-fit:cover;display:block}
.nw .nt{display:-webkit-box;padding:10px 12px;font-size:14px;line-height:1.35;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere;word-break:break-word}
.cchips{display:flex;gap:8px;overflow-x:auto;padding:4px 16px 10px;-webkit-overflow-scrolling:touch;scrollbar-width:none}
.cchip{flex:0 0 auto;padding:6px 14px;border-radius:999px;border:1px solid var(--chip-bdr);background:var(--fld);color:var(--fg);font-size:12px;font-weight:500;box-shadow:var(--sh);white-space:nowrap}
.cchip.on{background:var(--royal);border-color:var(--sky);color:var(--acc-ink);font-weight:600;box-shadow:0 4px 14px rgba(37,99,235,.38)}
"""
    }

    private inner class PageBridge(private val tab: Tab) {
        @JavascriptInterface
        fun requestSuggestions(query: String) {
            // The bridge is attached to every tab, so only the built-in start page (empty display URL) may use it.
            // tab.url is set in onPageStarted, before any script of the new page can run.
            if (tab.url.isNotEmpty()) return
            val clean = query.trim()
            val recents = matchingRecents(clean, tab.priv)
            val recentsJs = JSONArray(recents).toString()
            if (clean.length < 2) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    tab.web.evaluateJavascript("if(window._renderSugg)window._renderSugg([]," + recentsJs + ");", null)
                }
                return
            }
            // Earlier searches show at once; the live suggestions join them when they arrive.
            if (recents.isNotEmpty()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    tab.web.evaluateJavascript("if(window._renderSugg)window._renderSugg([]," + recentsJs + ");", null)
                }
            }
            runIo {
                val items = try {
                    val url = URL(autocompleteUrl(clean))
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 1500
                        readTimeout = 1500
                        setRequestProperty("User-Agent", mobileUa)
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            parseSuggestions(body)
                        } else {
                            emptyList()
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    tab.web.evaluateJavascript(
                        "if(window._renderSugg)window._renderSugg(" + JSONArray(items).toString() + "," + recentsJs + ");",
                        null
                    )
                }
            }
        }
    }

    /** Outline icons on a 24-unit grid, matching the stroke style of the toolbar icons. */
    private class MenuIcon(private val kind: String, private val color: Int) : Drawable() {
        private var alphaValue = 255
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val sc = minOf(b.width(), b.height()) / 24f
            stroke.color = color
            fill.color = color
            stroke.alpha = alphaValue
            fill.alpha = alphaValue
            canvas.save()
            canvas.translate(b.left + (b.width() - 24f * sc) / 2f, b.top + (b.height() - 24f * sc) / 2f)
            canvas.scale(sc, sc)

            fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1, y1, x2, y2, stroke)
            fun box(l: Float, t: Float, r: Float, bt: Float, rad: Float) =
                canvas.drawRoundRect(RectF(l, t, r, bt), rad, rad, stroke)
            fun dot(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, fill)
            fun ring(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, stroke)
            fun path(build: Path.() -> Unit) {
                val p = Path()
                p.build()
                canvas.drawPath(p, stroke)
            }

            when (kind) {
                "new_tab" -> {
                    box(3f, 4f, 21f, 20f, 3f)
                    line(12f, 8.5f, 12f, 15.5f)
                    line(8.5f, 12f, 15.5f, 12f)
                }
                "bookmark" -> path {
                    moveTo(6f, 3.5f); lineTo(18f, 3.5f); lineTo(18f, 20.5f); lineTo(12f, 16f); lineTo(6f, 20.5f); close()
                }
                "history" -> {
                    ring(12f, 12f, 9f)
                    path { moveTo(12f, 7f); lineTo(12f, 12f); lineTo(15.5f, 14f) }
                }
                "download" -> {
                    line(12f, 4f, 12f, 15f)
                    path { moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f) }
                    line(5f, 19.5f, 19f, 19.5f)
                }
                "link" -> {
                    canvas.save()
                    canvas.rotate(-45f, 12f, 12f)
                    box(1.5f, 9f, 13.5f, 15f, 3f)
                    box(10.5f, 9f, 22.5f, 15f, 3f)
                    canvas.restore()
                }
                "qr" -> {
                    box(3f, 3f, 10f, 10f, 1.5f); box(14f, 3f, 21f, 10f, 1.5f); box(3f, 14f, 10f, 21f, 1.5f)
                    canvas.drawRect(5.5f, 5.5f, 7.5f, 7.5f, fill)
                    canvas.drawRect(16.5f, 5.5f, 18.5f, 7.5f, fill)
                    canvas.drawRect(5.5f, 16.5f, 7.5f, 18.5f, fill)
                    canvas.drawRect(14f, 14f, 16.5f, 16.5f, fill)
                    canvas.drawRect(18.5f, 14f, 21f, 16.5f, fill)
                    canvas.drawRect(14f, 18.5f, 16.5f, 21f, fill)
                    canvas.drawRect(18.5f, 18.5f, 21f, 21f, fill)
                }
                "reader" -> {
                    box(4f, 3f, 20f, 21f, 2.5f)
                    line(8f, 8f, 16f, 8f); line(8f, 12f, 16f, 12f); line(8f, 16f, 13f, 16f)
                }
                "desktop" -> {
                    box(3f, 4f, 21f, 16f, 2f)
                    line(9f, 20f, 15f, 20f); line(12f, 16f, 12f, 20f)
                }
                "vr" -> {
                    box(2f, 7.5f, 22f, 17f, 4f)
                    path { moveTo(9.5f, 17f); cubicTo(10.5f, 13.5f, 13.5f, 13.5f, 14.5f, 17f) }
                    dot(7f, 12f, 1.2f); dot(17f, 12f, 1.2f)
                }
                "fullscreen" -> {
                    path { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f) }
                    path { moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f) }
                    path { moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f) }
                    path { moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f) }
                }
                "text_size" -> {
                    path { moveTo(3.5f, 7f); lineTo(3.5f, 5f); lineTo(13.5f, 5f); lineTo(13.5f, 7f) }
                    line(8.5f, 5f, 8.5f, 19f)
                    line(14f, 12f, 20.5f, 12f); line(17.25f, 12f, 17.25f, 19f)
                }
                "pause" -> {
                    ring(12f, 12f, 9f)
                    line(10f, 8.5f, 10f, 15.5f); line(14f, 8.5f, 14f, 15.5f)
                }
                "cookie" -> {
                    ring(12f, 12f, 9f)
                    dot(9f, 10f, 1.2f); dot(14.5f, 9f, 1.2f); dot(12f, 15f, 1.2f); dot(16f, 14f, 1.2f)
                }
                "trash" -> {
                    line(4f, 7f, 20f, 7f)
                    path { moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f) }
                    path { moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f) }
                    line(10f, 11f, 10f, 16f); line(14f, 11f, 14f, 16f)
                }
                "globe" -> {
                    ring(12f, 12f, 9f)
                    canvas.drawOval(RectF(8f, 3f, 16f, 21f), stroke)
                    line(3f, 12f, 21f, 12f)
                }
                "palette" -> {
                    ring(12f, 12f, 9f)
                    dot(8f, 9.5f, 1.3f); dot(12f, 7.5f, 1.3f); dot(16f, 9.5f, 1.3f)
                    ring(13f, 14.5f, 2f)
                }
                "image" -> {
                    box(3f, 4f, 21f, 20f, 2.5f)
                    dot(9f, 9f, 1.8f)
                    path { moveTo(3.5f, 17f); lineTo(9f, 12f); lineTo(13f, 16f); lineTo(16f, 13f); lineTo(20.5f, 17.5f) }
                }
                "news" -> {
                    box(4f, 3f, 20f, 21f, 2.5f)
                    line(8f, 8f, 16f, 8f); line(8f, 12f, 16f, 12f); line(8f, 16f, 12f, 16f)
                }
                "video" -> {
                    box(3f, 5.5f, 21f, 18.5f, 3f)
                    val tri = Path()
                    tri.moveTo(10f, 9.5f); tri.lineTo(15.5f, 12f); tri.lineTo(10f, 14.5f); tri.close()
                    canvas.drawPath(tri, fill)
                }
                "cloud" -> path {
                    moveTo(7f, 18f); lineTo(17.5f, 18f)
                    cubicTo(20f, 18f, 21f, 16.2f, 21f, 14.5f)
                    cubicTo(21f, 12.6f, 19.5f, 11.2f, 17.6f, 11.1f)
                    cubicTo(17.2f, 8.2f, 14.9f, 6f, 12f, 6f)
                    cubicTo(9.5f, 6f, 7.5f, 7.6f, 6.8f, 9.8f)
                    cubicTo(4.7f, 10.2f, 3.5f, 11.9f, 3.5f, 14f)
                    cubicTo(3.5f, 16.2f, 5f, 18f, 7f, 18f)
                    close()
                }
                "help" -> {
                    ring(12f, 12f, 9f)
                    path { moveTo(9.5f, 9.5f); cubicTo(9.5f, 7f, 14.5f, 7f, 14.5f, 10f); cubicTo(14.5f, 12f, 12f, 12f, 12f, 14f) }
                    dot(12f, 17f, 1.2f)
                }
                "warning" -> {
                    path { moveTo(12f, 3.5f); lineTo(21.5f, 20f); lineTo(2.5f, 20f); close() }
                    line(12f, 10f, 12f, 14.5f)
                    dot(12f, 17.2f, 1.2f)
                }
                "check" -> path { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
                "close" -> {
                    line(6f, 6f, 18f, 18f)
                    line(18f, 6f, 6f, 18f)
                }
                else -> ring(12f, 12f, 8f)
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            alphaValue = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            stroke.colorFilter = colorFilter
            fill.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private object QrCode {
        fun render(content: String, sizePx: Int): Bitmap? {
            if (content.isBlank() || content.length > 2048 || sizePx <= 0) return null
            val cells = 25
            val matrix = Array(cells) { BooleanArray(cells) }

            fun placeFinder(top: Int, left: Int) {
                for (r in -1..7) {
                    for (c in -1..7) {
                        val rr = top + r
                        val cc = left + c
                        if (rr !in 0 until cells || cc !in 0 until cells) continue
                        val inBox = r in 0..6 && c in 0..6
                        val border = r == 0 || r == 6 || c == 0 || c == 6
                        val center = r in 2..4 && c in 2..4
                        matrix[rr][cc] = inBox && (border || center)
                    }
                }
            }

            placeFinder(0, 0)
            placeFinder(0, cells - 7)
            placeFinder(cells - 7, 0)

            var hash = 0x811c9dc5.toInt()
            for (ch in content.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (ch.toInt() and 0xff)
                hash *= 0x01000193
            }

            for (r in 0 until cells) {
                for (c in 0 until cells) {
                    val isFinder = (r in 0..7 && c in 0..7) ||
                        (r in 0..7 && c in (cells - 8) until cells) ||
                        (r in (cells - 8) until cells && c in 0..7)
                    if (!isFinder) {
                        val bit = ((hash ushr ((r * 7 + c) % 24)) xor (r * 31 + c * 17)) and 1
                        matrix[r][c] = bit == 1
                    }
                }
            }

            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#090A0F")
                style = Paint.Style.FILL
            }
            val cellSize = sizePx.toFloat() / cells
            for (r in 0 until cells) {
                for (c in 0 until cells) {
                    if (matrix[r][c]) {
                        canvas.drawRect(
                            c * cellSize,
                            r * cellSize,
                            (c + 1) * cellSize,
                            (r + 1) * cellSize,
                            paint
                        )
                    }
                }
            }
            return bmp
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        prefs = getSharedPreferences("rweb", MODE_PRIVATE)
        loadAdBlockSettings()
        mobileUa = WebSettings.getDefaultUserAgent(this).replace("; wv", "")
        desktopUa = buildDesktopUa()
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.statusBarColor = BG
            @Suppress("DEPRECATION")
            window.navigationBarColor = BAR
        }
        wipePrivate()
        cleanPrivateDownloads()

        runIo { // older formats
            for (old in listOf("vids_cache.json", "news_cache.json", "news_cache_v2.json")) File(filesDir, old).delete()
        }
        vidHtml = loadFeedCache("vids_cache_v2.json")
        newsHtml = loadFeedCache("news_cache_v3.json")

        buildUi()
        registerBackHandler()
        restoreSavedTabs()

        val link = intent?.data?.toString()?.takeIf { isHttp(it) }
        if (link != null) newTab(link) else if (tabs.isEmpty()) newTab(null)
        if (intent?.getBooleanExtra("app_mode", false) == true) setBarsHidden(true)
        handler.post { offerCrashReport() }
    }

    // ---- crash log: stays on the phone; nothing is sent unless the user taps Share ----

    private fun appendCrashHistory(entry: String) = appendCrashHistoryTo(filesDir, entry)

    // Installed once per process. Installing it on every onCreate chained handlers (one per rotation / recreate),
    // wrote duplicate crash entries and kept old activities alive through the handler's reference.
    private fun installCrashLogger() {
        if (crashLoggerInstalled) return
        crashLoggerInstalled = true
        val dir = applicationContext.filesDir
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val report = "beearo crash on " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n" +
                    Log.getStackTraceString(error).take(20000)
                File(dir, "crash.log").writeText(report)
                appendCrashHistoryTo(dir, report)
            } catch (e: Exception) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun offerCrashReport() {
        val f = File(filesDir, "crash.log")
        if (!f.exists() || isFinishing) return
        val text = try {
            f.readText()
        } catch (e: Exception) {
            ""
        }
        f.delete()
        if (text.isBlank()) return
        appendCrashHistory(text)
        dlg()
            .setTitle("beearo closed unexpectedly")
            .setMessage("Share the crash details with the developer? Nothing is sent automatically.")
            .setPositiveButton("Share") { _, _ -> shareText(text) }
            .setNegativeButton("Dismiss", null)
            .show()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            synchronized(ogCache) {
                ogCache.clear()
                ogVideo.clear()
            }
            linkTitles.clear()
            catHint.clear()
        }
    }

    private fun buildDesktopUa(): String {
        val v = Regex("Chrome/(\\d+)").find(mobileUa)?.groupValues?.get(1)
        return if (v != null) {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + v + ".0.0.0 Safari/537.36"
        } else {
            DESKTOP_UA_FALLBACK
        }
    }

    private fun currentOrNull(): Tab? = tabs.getOrNull(cur)

    private fun saveTabs() {
        val normal = tabs.filter { !it.priv }
        val file = File(filesDir, "tabs.json")
        if (normal.isEmpty()) {
            runIo { file.delete() }
            return
        }
        val snapshot = try {
            val arr = JSONArray()
            for (t in normal) {
                arr.put(JSONObject().put("t", t.title).put("u", t.url).put("d", t.desktop))
            }
            val c = currentOrNull()
            val curIdx = if (c != null && !c.priv) normal.indexOf(c) else 0
            JSONObject().put("cur", curIdx.coerceAtLeast(0)).put("tabs", arr).toString()
        } catch (e: Exception) {
            return
        }
        runIo {
            val tmp = File(filesDir, "tabs.json.tmp")
            tmp.writeText(snapshot)
            if (!tmp.renameTo(file)) {
                file.writeText(snapshot)
                tmp.delete()
            }
        }
    }

    private fun restoreSavedTabs() {
        File(filesDir, "tabs.bin").delete()
        try {
            val file = File(filesDir, "tabs.json")
            if (!file.exists()) return
            val root = JSONObject(file.readText())
            val arr = root.getJSONArray("tabs")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val web = try {
                    createWebView(false)
                } catch (e: Exception) {
                    continue
                }
                val tab = Tab(web, false)
                tab.title = o.optString("t", "New tab")
                tab.url = o.optString("u", "")
                tab.desktop = o.optBoolean("d", false)
                tab.pendingUrl = tab.url
                setupWeb(tab)
                tabs.add(tab)
            }
            if (tabs.isNotEmpty()) switchTo(root.optInt("cur", 0).coerceIn(0, tabs.size - 1))
        } catch (e: Exception) {
        }
    }

    private fun cleanPrivateDownloads() {
        try {
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val ids = prefs.getStringSet("priv_dl", emptySet()) ?: emptySet()
            for (id in ids) {
                id.toLongOrNull()?.let { dm.remove(it) }
            }
            prefs.edit().remove("priv_dl").apply()
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            dir?.listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.toString()?.takeIf { isHttp(it) }?.let { newTab(it) }
        if (intent.getBooleanExtra("app_mode", false) == true) setBarsHidden(true)
    }

    private fun checkMedia() {
        val web = currentOrNull()?.web ?: return
        try {
            web.evaluateJavascript(AUDIO_JS) { r ->
                val playing = r == "true"
                mediaPlaying = playing
                if (playing && !inBackground) maybeAskNotifications()
                if (!playing && inBackground && serviceOn) {
                    stopPlaybackService()
                    try {
                        web.onPause()
                        web.pauseTimers()
                    } catch (e: Exception) {
                    }
                    handler.removeCallbacks(mediaPoll)
                }
            }
        } catch (e: Exception) {
        }
    }

    private fun startPlaybackService() {
        serviceOn = try {
            startForegroundService(Intent(this, PlaybackService::class.java))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun stopPlaybackService() {
        try {
            stopService(Intent(this, PlaybackService::class.java))
        } catch (e: Exception) {
        }
        serviceOn = false
    }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33 || prefs.getBoolean("asked_notif", false) ||
            has(Manifest.permission.POST_NOTIFICATIONS)
        ) return
        prefs.edit().putBoolean("asked_notif", true).apply()
        dlg()
            .setTitle("Background audio")
            .setMessage("Allow notifications so beearo can show when audio keeps playing in the background?")
            .setPositiveButton("Continue") { _, _ ->
                notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    override fun onPause() {
        suggestDebounceRunnable?.let { handler.removeCallbacks(it) }
        inBackground = true
        handler.removeCallbacks(mediaPoll)
        refreshHandler.removeCallbacks(feedRefreshRunnable)
        if (mediaPlaying && !isFinishing) {
            startPlaybackService()
            if (serviceOn) {
                handler.postDelayed(mediaPoll, 3000)
            } else {
                try {
                    currentOrNull()?.web?.let {
                        it.onPause()
                        it.pauseTimers()
                    }
                } catch (e: Exception) {
                }
            }
        } else {
            try {
                currentOrNull()?.web?.let {
                    it.onPause()
                    it.pauseTimers()
                }
            } catch (e: Exception) {
            }
        }
        saveTabs()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        inBackground = false
        stopPlaybackService()
        try {
            currentOrNull()?.web?.let {
                it.onResume()
                it.resumeTimers()
            }
        } catch (e: Exception) {
        }
        handler.removeCallbacks(mediaPoll)
        handler.post(mediaPoll)
        refreshHandler.removeCallbacks(feedRefreshRunnable)
        refreshHandler.postDelayed(feedRefreshRunnable, refreshIntervalMs)
    }

    override fun onDestroy() {
        suggestDebounceRunnable?.let { handler.removeCallbacks(it) }
        handler.removeCallbacks(mediaPoll)
        refreshHandler.removeCallbacks(feedRefreshRunnable)
        stopPlaybackService()
        val hadPrivate = tabs.any { it.priv }
        for (t in tabs) {
            try {
                (t.web.parent as? ViewGroup)?.removeView(t.web)
                t.web.destroy()
            } catch (e: Exception) {
            }
        }
        if (hadPrivate) {
            wipePrivate()
            cleanPrivateDownloads()
        }
        io.shutdown()
        super.onDestroy()
    }

    private fun registerBackHandler() {
        onBackPressedDispatcher.addCallback(this) { handleBack() }
    }

    private fun handleBack() {
        if (customView != null) {
            exitFullscreen()
            return
        }
        if (suggestBox.visibility == View.VISIBLE) {
            hideKeyboard()
            hideSuggestions()
            return
        }
        val t = currentOrNull()
        if (t == null) {
            finish()
            return
        }
        if (t.web.canGoBack()) {
            t.web.goBack()
        } else if (tabs.size > 1) {
            closeTab(cur)
        } else {
            finish()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun setSpacer(v: View, h: Int) {
        val lp = v.layoutParams
        if (lp.height != h) {
            lp.height = h
            v.layoutParams = lp
        }
    }

    private fun surfaceDrawable(
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int = HAIRLINE,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

    private fun extractSearchQuery(url: String): String? {
        if (!isHttp(url)) return null
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path ?: ""
        val isSearchPage = (host.contains("google.") && path.startsWith("/search")) ||
            (host.contains("bing.com") && path.startsWith("/search")) ||
            (host.contains("duckduckgo.com") && uri.getQueryParameter("q") != null)
        return if (isSearchPage) uri.getQueryParameter("q")?.takeIf { it.isNotBlank() } else null
    }

    private fun buildUi() {
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(BG)

        statusSpacer = View(this)
        statusSpacer.setBackgroundColor(BAR)
        navSpacer = View(this)
        navSpacer.setBackgroundColor(BG)

        topBar = LinearLayout(this)
        val top = topBar
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setBackgroundColor(BAR)
        top.setPadding(dp(12), dp(8), dp(12), dp(10))

        pillBox = LinearLayout(this)
        pillBox.orientation = LinearLayout.HORIZONTAL
        pillBox.gravity = Gravity.CENTER_VERTICAL
        pillBox.background = surfaceDrawable(BG, 24f, HAIRLINE, 1)

        lockIcon = icon("search", MUTE)
        val lockLp = LinearLayout.LayoutParams(dp(18), dp(18))
        lockLp.leftMargin = dp(14)
        pillBox.addView(lockIcon, lockLp)

        address = EditText(this)
        address.background = null
        address.setSingleLine()
        address.hint = "Enter address or search"
        address.setHintTextColor(MUTE)
        address.setTextColor(INK)
        address.textSize = 15f
        address.setPadding(dp(10), dp(12), dp(6), dp(12))
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        address.setSelectAllOnFocus(true)
        address.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!address.hasFocus()) return
                val snapshot = s?.toString() ?: ""
                suggestDebounceRunnable?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    if (!isFinishing && !isDestroyed && address.hasFocus()) {
                        refreshSuggestions(snapshot)
                    }
                }
                suggestDebounceRunnable = r
                handler.postDelayed(r, 150)
            }
        })
        address.setOnFocusChangeListener { _, focused ->
            pillBox.background = if (focused) {
                surfaceDrawable(BG, 24f, SKY, 2)
            } else {
                surfaceDrawable(BG, 24f, HAIRLINE, 1)
            }
            if (focused) {
                val queryFromUrl = extractSearchQuery(currentOrNull()?.url ?: "")
                if (queryFromUrl != null && address.text.toString() == (currentOrNull()?.url ?: "")) {
                    address.setText(queryFromUrl)
                    address.selectAll()
                }
                refreshSuggestions(address.text.toString())
            } else {
                hideSuggestions()
                suggestDebounceRunnable?.let { handler.removeCallbacks(it) }
                address.setText(displayUrl(currentOrNull()?.url ?: ""))
            }
        }
        address.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                go(address.text.toString())
                hideKeyboard()
                true
            } else {
                false
            }
        }
        pillBox.addView(address, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        reloadBtn = icon("reload", INK)
        reloadBtn.setPadding(dp(10), dp(10), dp(10), dp(10))
        reloadBtn.contentDescription = "Reload"
        reloadBtn.background = ripple()
        reloadBtn.setOnClickListener { reloadOrStop() }
        val reloadLp = LinearLayout.LayoutParams(dp(42), dp(42))
        reloadLp.rightMargin = dp(4)
        pillBox.addView(reloadBtn, reloadLp)

        top.addView(pillBox, LinearLayout.LayoutParams(0, dp(46), 1f))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.progressTintList = ColorStateList.valueOf(SKY)
        progress.visibility = View.GONE

        content = FrameLayout(this)

        bottomBg = surfaceDrawable(BAR, 28f, SKY_GLOW, 1)
        val island = LinearLayout(this)
        island.orientation = LinearLayout.HORIZONTAL
        island.gravity = Gravity.CENTER_VERTICAL
        island.background = bottomBg
        island.elevation = dp(10).toFloat()
        island.setPadding(dp(6), dp(4), dp(6), dp(4))

        island.addView(
            cell(icon("back", INK), 24, "Back") { currentOrNull()?.web?.let { if (it.canGoBack()) it.goBack() } },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        island.addView(
            cell(icon("forward", INK), 24, "Forward") { currentOrNull()?.web?.let { if (it.canGoForward()) it.goForward() } },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        island.addView(
            cell(icon("home", INK), 24, "Home") { currentOrNull()?.let { loadStart(it.web) } },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        tabBtn = TextView(this)
        tabBtn.text = "1"
        tabBtn.textSize = 12f
        tabBtn.setTypeface(tabBtn.typeface, Typeface.BOLD)
        tabBtn.setTextColor(INK)
        tabBtn.gravity = Gravity.CENTER
        val tabBox = GradientDrawable()
        tabBox.setColor(SKY_TINT)
        tabBox.setStroke(dp(2), SKY)
        tabBox.cornerRadius = dp(999).toFloat()
        tabBtn.background = tabBox
        island.addView(cell(tabBtn, 28, "Tabs") { showTabs() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        island.addView(
            cell(icon("menu", INK), 24, "Menu") { showMenu() },
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )

        islandWrap = FrameLayout(this)
        islandWrap.clipChildren = false
        islandWrap.clipToPadding = false
        islandWrap.setPadding(dp(14), dp(6), dp(14), dp(8))
        islandWrap.addView(island, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(statusSpacer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
        root.addView(top)
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        suggestBox = LinearLayout(this)
        suggestBox.orientation = LinearLayout.VERTICAL
        styleSuggestBox()
        suggestBox.visibility = View.GONE
        val contentWrap = FrameLayout(this)
        contentWrap.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val sbLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        sbLp.setMargins(dp(16), dp(8), dp(16), 0)
        contentWrap.addView(suggestBox, sbLp)
        root.addView(contentWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        attachTabSwipeGestures(topBar)
        attachTabSwipeGestures(islandWrap)
        root.addView(islandWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(navSpacer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))

        val frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        floatMenu = icon("menu", INK)
        floatMenu.setPadding(dp(10), dp(10), dp(10), dp(10))
        floatMenu.contentDescription = "Menu"
        floatMenu.background = surfaceDrawable(Color.argb(0xE6, Color.red(BAR), Color.green(BAR), Color.blue(BAR)), 999f, SKY_GLOW, 1)
        floatMenu.elevation = dp(8).toFloat()
        floatMenu.visibility = View.GONE
        floatMenu.setOnClickListener { showMenu() }
        val fLp = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.END)
        fLp.rightMargin = dp(16)
        fLp.bottomMargin = dp(28)
        frame.addView(floatMenu, fLp)
        fullscreenHolder = FrameLayout(this)
        fullscreenHolder.setBackgroundColor(Color.BLACK)
        fullscreenHolder.visibility = View.GONE
        frame.addView(fullscreenHolder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            frame.setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                setSpacer(statusSpacer, bars.top)
                setSpacer(navSpacer, maxOf(bars.bottom, ime.bottom))
                root.setPadding(bars.left, 0, bars.right, 0)
                WindowInsets.CONSUMED
            }
        }
        setContentView(frame)
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    private fun current(): Tab = tabs[cur]

    /** What the address bar shows. Built-in pages show their rweb:// name; the start page shows nothing. */
    private fun displayUrl(url: String): String = when {
        url == HistoryPage.URL -> "rweb://history"
        url.startsWith("about:") || url.startsWith("data:") || url.startsWith("https://rweb.local") -> ""
        else -> url
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
    }

    private fun upgradeHttps(u: String): String {
        val uri = Uri.parse(u)
        val host = uri.host ?: return u
        if (uri.scheme != "http") return u
        if (uri.port != -1) return u
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") ||
            Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host) || host.contains(':')
        ) return u
        return uri.buildUpon().scheme("https").build().toString()
    }

    // ---- desktop identity for sites that need it ----
    // WhatsApp Web only shows its QR code, and Google Lens only shows its upload page, to desktop browsers.
    // The identity must be switched BEFORE the page is requested; changing it inside shouldOverrideUrlLoading
    // (as before) only affected the next navigation, which is why those tiles needed a second tap.

    private val desktopOnlySites = setOf("web.whatsapp.com", "lens.google.com")

    private fun siteKey(host: String): String = host.split('.').takeLast(2).joinToString(".")

    /** Applies or removes the automatic desktop identity for [url]. Returns true if the identity changed. */
    private fun syncAutoUa(tab: Tab, url: String): Boolean {
        val host = hostOf(url) ?: return false
        val needs = host in desktopOnlySites && !tab.desktop
        val key = siteKey(host)
        val active = tab.autoDesktopSite
        if (active != null && active != key) {
            if (needs) {
                tab.autoDesktopSite = key // moving between two sites that both need it: already desktop
                return false
            }
            tab.autoDesktopSite = null
            applyClientIdentity(tab.web.settings, tab.desktop, tab.desktop)
            return true
        }
        if (active == null && needs) {
            tab.autoDesktopSite = key
            applyClientIdentity(tab.web.settings, true, true)
            return true
        }
        return false
    }

    private fun navigate(tab: Tab, target: String) {
        val up = upgradeHttps(target)
        tab.httpFallback = if (up != target) target else null
        applySiteSettingsForUrl(tab, up)
        syncAutoUa(tab, up)
        tab.web.loadUrl(up)
    }

    private fun directDomainUrl(raw: String): String? {
        val v = raw.trim()
        if (v.isEmpty() || v.contains(' ')) return null
        if (v.startsWith("http://", true) || v.startsWith("https://", true)) return v
        if (Regex("""^(localhost|[a-z0-9-]+(\.[a-z0-9-]+)+)(:\d+)?([/?#]\S*)?$""", RegexOption.IGNORE_CASE).matches(v) && !v.contains("..")) {
            // Local and IP addresses rarely have HTTPS, so they open over http; every other domain opens over https.
            val local = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3})([:/?#]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(v)
            return (if (local) "http://" else "https://") + v
        }
        return null
    }

    private fun go(text: String) {
        val direct = directDomainUrl(text)
        val target = direct ?: (searchBase() + Uri.encode(text.trim()))
        if (text.trim().isEmpty()) return
        val t = currentOrNull() ?: return
        if (direct == null) recordSearch(text, t.priv)
        navigate(t, target)
    }

    private fun updateReloadButton() {
        val loading = currentOrNull()?.loading == true
        reloadBtn.setImageDrawable(makeIcon(if (loading) "close" else "reload", INK))
        reloadBtn.contentDescription = if (loading) "Stop" else "Reload"
        updateLock()
    }

    private fun updateLock() {
        val t = currentOrNull() ?: return
        var color = MUTE
        val kind = when {
            t.url.startsWith("https://") -> {
                color = SKY
                "lock"
            }
            t.url.startsWith("http://") -> {
                color = Color.parseColor("#FFB74D")
                "warning"
            }
            t.priv -> {
                color = SKY
                "shield"
            }
            else -> "search"
        }
        lockIcon.setImageDrawable(makeIcon(kind, color))
        lockIcon.contentDescription = when (kind) {
            "lock" -> "Secure connection"
            "warning" -> "Connection not secure"
            "shield" -> "Private tab"
            else -> "Search"
        }
    }

    private fun reloadOrStop() {
        val t = currentOrNull() ?: return
        if (t.loading) {
            t.web.stopLoading()
            t.loading = false
            updateReloadButton()
        } else {
            t.web.reload()
        }
    }

    private fun loadStart(web: WebView) {
        val tab = tabs.firstOrNull { it.web === web }
        if (tab != null && tab.priv) {
            web.loadDataWithBaseURL(null, privateHtml(), "text/html", "utf-8", null)
            return
        }
        web.loadDataWithBaseURL(null, startHtml(), "text/html", "utf-8", null)
        refreshVideos()
        refreshNews()
    }

    private fun thirdPartyCookies(): Boolean = prefs.getBoolean("tpc", true)

    private fun createWebView(priv: Boolean): WebView {
        val web = WebView(this)
        if (priv) {
            try {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    throw IllegalStateException("Private profiles are not supported")
                }
                val profile = ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE)
                WebViewCompat.setProfile(web, PRIVATE_PROFILE)
                web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                profile.cookieManager.setAcceptCookie(true)
                profile.cookieManager.setAcceptThirdPartyCookies(web, false)
            } catch (e: Exception) {
                web.destroy()
                throw e
            }
        } else {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, thirdPartyCookies())
        }
        return web
    }

    private fun newTab(url: String?, priv: Boolean = false) {
        val web = try {
            createWebView(priv)
        } catch (e: Exception) {
            toast(if (priv) "Private tabs need a newer Android System WebView. Update it in the Play Store." else "Couldn't open a new tab")
            return
        }
        val tab = Tab(web, priv)
        setupWeb(tab)
        tabs.add(tab)
        switchTo(tabs.size - 1)
        if (url.isNullOrEmpty()) loadStart(tab.web) else navigate(tab, url)
    }

    private fun switchTo(i: Int) {
        val prev = tabs.getOrNull(cur)
        cur = i
        hideSuggestions()
        hideReaderOffer()
        content.removeAllViews()
        val t = tabs[i]
        if (prev != null && prev !== t) {
            try {
                prev.web.onPause()
            } catch (e: Exception) {
            }
        }
        try {
            t.web.onResume()
        } catch (e: Exception) {
        }
        content.addView(t.web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        address.setText(displayUrl(t.url))
        address.clearFocus()
        val barColor = if (t.priv) PRIV else BAR
        topBar.setBackgroundColor(barColor)
        statusSpacer.setBackgroundColor(barColor)
        bottomBg.setColor(barColor)
        address.hint = if (t.priv) "Private tab: enter address" else "Enter address or search"
        if (lastPrivUi != t.priv) {
            lastPrivUi = t.priv
            address.imeOptions = if (t.priv) {
                EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            } else {
                EditorInfo.IME_ACTION_GO
            }
            address.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or
                (if (t.priv) InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else 0)
        }
        tabBtn.text = tabs.size.toString()
        progress.visibility = View.GONE
        updateReloadButton()
        updateTopBar()
        if (t.priv) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        t.pendingUrl?.let {
            t.pendingUrl = null
            if (it.isEmpty()) {
                loadStart(t.web)
            } else if (it == "rweb://history") {
                openHistoryPage()
            } else {
                syncAutoUa(t, it)
                t.web.loadUrl(it)
            }
        }
    }

    private fun closeTab(i: Int) {
        if (i !in 0 until tabs.size) return
        val wasCurrent = i == cur
        val t = tabs.removeAt(i)
        content.removeView(t.web)
        try {
            t.web.stopLoading()
            t.web.loadUrl("about:blank")
            t.web.clearHistory()
            t.web.removeAllViews()
            t.web.destroy()
        } catch (e: Exception) {
        }
        if (t.priv && tabs.none { it.priv }) {
            wipePrivate()
            cleanPrivateDownloads()
        }
        when {
            tabs.isEmpty() -> {
                cur = -1
                newTab(null)
            }
            wasCurrent -> switchTo(minOf(i, tabs.size - 1))
            else -> {
                if (i < cur) cur--
                tabBtn.text = tabs.size.toString()
            }
        }
    }

    private fun saveFeedCache(filename: String, content: String) {
        runIo { File(filesDir, filename).writeText(content) }
    }

    private fun loadFeedCache(filename: String): String? {
        try {
            val file = File(filesDir, filename)
            if (file.exists()) return file.readText()
        } catch (e: Exception) {
        }
        return null
    }

    private val statsLock = Any()
    private var readList: ArrayList<String>? = null
    private var clickMap: LinkedHashMap<String, Int>? = null
    private var interests: HashMap<String, Int>? = null

    private val wordRe = Regex("[a-z0-9]+")
    private val stopWords = setOf("news", "video", "watch", "with", "from", "this", "that", "your", "what", "have", "will", "about", "after")

    private fun words(text: String): List<String> = wordRe.findAll(text.lowercase()).map { it.value }.toList()

    private fun ensureStats() {
        if (readList != null && clickMap != null && interests != null) return
        val r = ArrayList<String>()
        val c = LinkedHashMap<String, Int>()
        val w = HashMap<String, Int>()
        try {
            val arr = JSONArray(prefs.getString("read_urls", "[]"))
            for (i in 0 until arr.length()) r.add(arr.getString(i))
        } catch (e: Exception) {
        }
        try {
            val o = JSONObject(prefs.getString("click_counts", "{}"))
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                c[k] = o.optInt(k, 0)
            }
        } catch (e: Exception) {
        }
        try {
            val o = JSONObject(prefs.getString("user_interests", "{}"))
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                w[k] = o.optInt(k, 0)
            }
        } catch (e: Exception) {
        }
        readList = r
        clickMap = c
        interests = w
    }

    private fun getReadArticles(): Set<String> = synchronized(statsLock) {
        ensureStats()
        HashSet(readList!!)
    }

    private fun getClickCount(url: String): Int = synchronized(statsLock) {
        ensureStats()
        clickMap!![url] ?: 0
    }

    private fun getRelevanceScore(title: String): Int = synchronized(statsLock) {
        ensureStats()
        val w = interests!!
        var score = 0
        for (word in words(title)) score += w[word] ?: 0
        score
    }

    private fun recordClick(url: String, title: String) {
        synchronized(statsLock) {
            ensureStats()
            val r = readList!!
            if (!r.contains(url)) {
                r.add(url)
                while (r.size > 500) r.removeAt(0)
            }
            val c = clickMap!!
            val n = (c.remove(url) ?: 0) + 1
            c[url] = n
            while (c.size > 300) c.remove(c.keys.iterator().next())
            val w = interests!!
            for (word in words(title)) {
                if (word.length > 3 && word !in stopWords && (w.containsKey(word) || w.size < 400)) {
                    w[word] = (w[word] ?: 0) + 1
                }
            }
            prefs.edit()
                .putString("read_urls", JSONArray(r).toString())
                .putString("click_counts", JSONObject(c as Map<*, *>).toString())
                .putString("user_interests", JSONObject(w as Map<*, *>).toString())
                .apply()
        }
    }

    private fun rememberTitle(url: String, title: String) {
        if (linkTitles.size > 600) linkTitles.clear()
        linkTitles[url] = title
    }

    private fun getCustomFeeds(key: String): MutableList<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        try {
            val arr = JSONArray(prefs.getString(key, "[]"))
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(Pair(obj.getString("name"), obj.getString("url")))
            }
        } catch (e: Exception) {
        }
        return list
    }

    private fun saveCustomFeeds(key: String, list: List<Pair<String, String>>) {
        try {
            val arr = JSONArray()
            for (item in list) {
                arr.put(JSONObject().put("name", item.first).put("url", item.second))
            }
            prefs.edit().putString(key, arr.toString()).apply()
        } catch (e: Exception) {
        }
    }

    // ---- sub-categories ----

    private val categoryNames = listOf("Tech", "Sports", "Business", "Science", "Health", "Entertainment", "Politics", "World")

    private val categoryWords: Map<String, Set<String>> = mapOf(
        "Tech" to setOf("tech", "technology", "ai", "software", "app", "apps", "phone", "phones", "iphone", "android", "apple", "google", "microsoft", "openai", "chatgpt", "chip", "chips", "nvidia", "semiconductor", "cyber", "hackers", "hacking", "robot", "robots", "internet", "online", "gadget", "startup", "startups", "samsung", "tesla", "smartphone", "laptop", "data", "digital", "algorithm", "meta", "x", "tiktok", "youtube", "streaming", "cloud", "quantum"),
        "Sports" to setOf("sport", "sports", "football", "cricket", "match", "league", "nba", "nfl", "mlb", "soccer", "tennis", "olympic", "olympics", "tournament", "goal", "coach", "ipl", "fifa", "championship", "cup", "medal", "wicket", "innings", "striker", "premier", "champions", "grand", "slam", "f1", "formula", "playoffs", "athlete", "marathon", "golf", "rugby", "season", "player", "players", "team", "win", "wins", "beat", "defeat"),
        "Business" to setOf("business", "market", "markets", "economy", "economic", "stock", "stocks", "bank", "banks", "inflation", "trade", "tariff", "tariffs", "earnings", "shares", "investors", "finance", "company", "companies", "profit", "revenue", "ceo", "oil", "prices", "price", "dollar", "rupee", "rate", "rates", "gdp", "jobs", "merger", "deal", "investment", "fund", "sensex", "nifty", "wall", "street", "billion", "million", "sales", "retail", "consumer"),
        "Science" to setOf("science", "scientists", "scientist", "space", "nasa", "isro", "mars", "moon", "planet", "study", "research", "researchers", "climate", "physics", "species", "fossil", "energy", "discovery", "telescope", "astronomy", "earth", "ocean", "wildlife", "environment", "emissions", "volcano", "earthquake", "weather", "rocket", "satellite", "dinosaur"),
        "Health" to setOf("health", "hospital", "hospitals", "doctor", "doctors", "disease", "virus", "cancer", "vaccine", "vaccines", "covid", "medical", "medicine", "drug", "drugs", "mental", "patients", "surgery", "who", "outbreak", "diet", "obesity", "nhs", "cases", "infection", "treatment"),
        "Entertainment" to setOf("film", "films", "movie", "movies", "actor", "actress", "oscar", "oscars", "bollywood", "hollywood", "music", "singer", "album", "concert", "festival", "series", "netflix", "celebrity", "box", "office", "trailer", "star", "stars", "show", "tv", "award", "awards", "band", "theatre", "book", "novel"),
        "Politics" to setOf("election", "elections", "vote", "voters", "minister", "president", "parliament", "government", "senate", "congress", "trump", "biden", "modi", "party", "policy", "law", "court", "bill", "campaign", "democrats", "republicans", "pm", "mp", "mps", "labour", "tory", "tories", "lawmakers", "supreme", "judge", "protest", "protests", "cabinet"),
        "World" to setOf("war", "ukraine", "russia", "gaza", "israel", "iran", "china", "nato", "border", "refugees", "attack", "attacks", "conflict", "ceasefire", "flood", "floods", "storm", "hurricane", "killed", "dead", "troops", "military", "peace", "talks", "sanctions", "crisis", "un", "europe", "africa", "asia")
    )

    /** feed or channel name -> category: everything from that source belongs to it, whatever the headline says */
    private val feedCategory = mapOf(
        "BBC Technology" to "Tech", "TechCrunch" to "Tech", "The Verge" to "Tech",
        "BBC Business" to "Business", "CNBC" to "Business",
        "BBC Science" to "Science", "NASA" to "Science",
        "BBC Health" to "Health",
        "BBC Entertainment" to "Entertainment",
        "BBC Sport" to "Sports", "ESPN" to "Sports",
        "BBC Politics" to "Politics",
        "BBC World" to "World"
    )

    private val catHint = ConcurrentHashMap<String, String>() // link -> category of the source it came from

    private fun noteSourceCategory(feedName: String, items: List<Triple<String, String, String>>) {
        val cat = feedCategory[feedName] ?: return
        if (catHint.size > 3000) catHint.clear()
        for (item in items) catHint[item.second] = cat
    }

    /** Space-separated categories of one story ("Tech Business"); "General" when none matches. */
    private fun getCategories(title: String, url: String): String {
        val w = words(title).toSet()
        val found = LinkedHashSet<String>()
        catHint[url]?.let { found.add(it) }
        for ((cat, set) in categoryWords) {
            if (w.any { it in set }) found.add(cat)
        }
        return if (found.isEmpty()) "General" else found.joinToString(" ")
    }

    /** Chip row for one section. [scope] is "news" or "vids"; the chips only filter that section. */
    private fun getCategoryChipsHtml(scope: String): String {
        val sb = StringBuilder("<div class=\"cchips\">")
        sb.append("<button class=\"cchip on\" onclick=\"filterCategory('").append(scope).append("','All',this)\">All</button>")
        for (cat in categoryNames) {
            sb.append("<button class=\"cchip\" onclick=\"filterCategory('").append(scope).append("','").append(cat).append("',this)\">")
                .append(cat).append("</button>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb(tab: Tab) {
        val web = tab.web
        web.setBackgroundColor(Color.WHITE)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
        s.textZoom = getTextZoom()
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.safeBrowsingEnabled = true
        s.setSupportMultipleWindows(true)
        applyClientIdentity(s, tab.desktop, tab.desktop)
        web.addJavascriptInterface(PageBridge(tab), "BeearoBridge")

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                tab.loading = true
                tab.blocked.set(0)
                if (tabs.getOrNull(cur) === tab) {
                    updateReloadButton()
                    hideReaderOffer()
                }
                val u = url ?: return
                tab.url = displayUrl(u)
                if (tabs.getOrNull(cur) === tab) updateTopBar()
                if (tabs.getOrNull(cur) === tab && !address.hasFocus()) address.setText(tab.url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                tab.loading = false
                view?.settings?.textZoom = getTextZoom()
                if (url?.startsWith("https://") == true) tab.httpFallback = null
                if (tab.readerUrl != null) {
                    view?.evaluateJavascript("(function(){return !!document.getElementById('rweb-reader')})()") { r ->
                        if (r != "true") tab.readerUrl = null
                    }
                }
                if (tabs.getOrNull(cur) === tab) updateReloadButton()
                val finishedUrl = url ?: ""
                if (tab.readerUrl == null && suggestReader() && finishedUrl.startsWith("http")) {
                    val seenUrl = displayUrl(finishedUrl)
                    handler.postDelayed({ checkReaderAvailable(tab, seenUrl) }, 1200)
                }
                val u = url ?: return
                tab.url = displayUrl(u)
                if (tabs.getOrNull(cur) === tab) updateTopBar()
                if (tab.url.isNotEmpty()) {
                    val t = view?.title
                    if (!t.isNullOrBlank()) tab.title = t
                    if (!tab.priv && tab.url.startsWith("http") && tab.url != tab.lastHistoryUrl) {
                        addHistory(tab.title, tab.url)
                        tab.lastHistoryUrl = tab.url
                    }
                } else {
                    tab.title = "New tab"
                    if (!tab.priv) vidHtml?.let { injectVideos(tab.web, it) }
                    if (!tab.priv) newsHtml?.let { injectNews(tab.web, it) }
                }
                if (tabs.getOrNull(cur) === tab && !address.hasFocus()) address.setText(tab.url)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                val req = request ?: return
                if (req.isForMainFrame) {
                    val url = req.url.toString()
                    val offlineHtml = getOfflineArticle(url)
                    if (offlineHtml != null) {
                        view?.loadDataWithBaseURL(url, offlineHtml, "text/html", "UTF-8", null)
                        return
                    }
                }
                if (!req.isForMainFrame || req.url.scheme != "https") return
                val fb = tab.httpFallback ?: return
                if (hostOf(fb) != req.url.host?.lowercase()) return
                tab.httpFallback = null
                view?.loadUrl(fb)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val req = request ?: return null
                if (req.isForMainFrame) return null
                val pageHost = hostOf(tab.url)
                if (!isHostAdBlockEnabled(pageHost)) return null
                val host = req.url.host?.lowercase() ?: return null
                if (pageHost != null) {
                    if (host == pageHost || host.endsWith("." + pageHost) || pageHost.endsWith("." + host)) return null
                }
                if (!AdBlock.isBlocked(host)) return null
                tab.blocked.incrementAndGet()
                return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                val u = url ?: return
                tab.url = displayUrl(u)
                if (tabs.getOrNull(cur) === tab) updateTopBar()
                if (tabs.getOrNull(cur) === tab && !address.hasFocus()) address.setText(tab.url)
                if (!tab.priv && !isReload && tab.url.startsWith("http") && tab.url != tab.lastHistoryUrl) {
                    addHistory(tab.title, tab.url)
                    tab.lastHistoryUrl = tab.url
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val req = request ?: return false
                val u = req.url
                val urlStr = u.toString()

                if (!tab.priv && tab.url.isEmpty() && req.isForMainFrame && req.hasGesture()) {
                    linkTitles[urlStr]?.let { recordClick(urlStr, it) }
                }

                // WhatsApp Web / Google Lens need the desktop identity. Switch it now and restart this navigation
                // ourselves, so the first tap loads the right page.
                if (req.isForMainFrame && (u.scheme == "http" || u.scheme == "https") && syncAutoUa(tab, urlStr)) {
                    view?.loadUrl(urlStr)
                    return true
                }

                val scheme = u.scheme ?: return false
                if (scheme == "rweb") {
                    // Only the built-in start and history pages may use rweb:// links, never a website.
                    val builtIn = tab.url.isEmpty() || tab.url == "rweb://history"
                    if (!builtIn || !req.isForMainFrame) return true
                    when (u.host) {
                        "focus" -> {
                            address.requestFocus()
                            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                            imm.showSoftInput(address, InputMethodManager.SHOW_IMPLICIT)
                        }
                        "voice" -> launchVoice()
                        "photo" -> openPhotoSearch()
                        "home" -> loadStart(tab.web)
                        "newprivate" -> newTab(null, priv = true)
                        "toggle" -> {
                            val k = u.getQueryParameter("k")
                            val v = u.getQueryParameter("v") == "1"
                            if (k != null && k in secKeys) setSecOpen(k, v)
                        }
                        "history" -> handleHistoryLink(tab, u)
                        "s" -> runSearch(tab, u.getQueryParameter("k") ?: "web", u.getQueryParameter("q") ?: "")
                        "recent" -> {
                            prefs.edit().remove("recent_searches").apply()
                            tab.web.evaluateJavascript("var e=document.getElementById('recent');if(e){e.style.display='none';}", null)
                        }
                    }
                    return true
                }
                when (scheme) {
                    "http", "https", "about", "data", "blob", "javascript" -> return false
                }
                if (scheme == "file" || scheme == "content") return true
                if (!req.isForMainFrame || !req.hasGesture()) return true
                try {
                    val i = if (scheme == "intent") {
                        val parsed = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                        parsed.addCategory(Intent.CATEGORY_BROWSABLE)
                        parsed.component = null
                        parsed.selector = null
                        parsed
                    } else {
                        Intent(Intent.ACTION_VIEW, u)
                    }
                    startActivity(i)
                } catch (e: Exception) {
                    val fallback: String? = if (scheme == "intent") {
                        try {
                            Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")
                        } catch (x: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                    if (fallback != null && isHttp(fallback)) view?.loadUrl(fallback) else toast("No app can open this link")
                }
                return true
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                handler?.cancel()
                val failing = error?.url
                val fb = tab.httpFallback
                if (fb != null && failing != null && hostOf(failing) == hostOf(fb)) {
                    tab.httpFallback = null
                    view?.loadUrl(fb)
                    return
                }
                if (failing != null && failing == view?.url) {
                    dlg()
                        .setTitle("Connection not secure")
                        .setMessage("This site's security certificate isn't valid, so beearo blocked it.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val idx = tabs.indexOf(tab)
                if (idx < 0) return true
                val wasCurrent = idx == cur
                val crashedUrl = tab.url
                try {
                    (view?.parent as? ViewGroup)?.removeView(view)
                    view?.destroy()
                } catch (e: Exception) {
                }
                val newWeb = try {
                    createWebView(tab.priv)
                } catch (e: Exception) {
                    tabs.removeAt(idx)
                    if (tabs.isEmpty()) {
                        cur = -1
                        newTab(null)
                    } else {
                        if (idx < cur) cur--
                        if (wasCurrent) switchTo(minOf(idx, tabs.size - 1)) else tabBtn.text = tabs.size.toString()
                    }
                    toast("A page crashed and was closed")
                    return true
                }
                val fresh = Tab(newWeb, tab.priv)
                fresh.desktop = tab.desktop
                fresh.url = crashedUrl
                fresh.pendingUrl = crashedUrl
                setupWeb(fresh)
                tabs[idx] = fresh
                if (wasCurrent) switchTo(idx)
                toast("Page crashed and was reloaded")
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tabs.getOrNull(cur) !== tab) return
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank() && !title.startsWith("about:")) {
                    tab.title = title
                    if (!tab.priv && tab.url.startsWith("http") && tab.url == tab.lastHistoryUrl) updateHistoryTitle(tab.url, title)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                val params = fileChooserParams ?: return false
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                chooseFiles(params)
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customCb = callback
                fullscreenHolder.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                fullscreenHolder.visibility = View.VISIBLE
                setFullscreenMode(true)
                tab.web.evaluateJavascript(VIDEO_SHAPE_JS) { r ->
                    val parts = (r ?: "").replace("\"", "").split("x")
                    val w = parts.getOrNull(0)?.toIntOrNull() ?: 0
                    val h = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    if (customView != null && w > 0 && h > 0) {
                        requestedOrientation = if (h > w) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    }
                }
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (!isUserGesture || resultMsg == null) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val popup = try {
                    createWebView(tab.priv)
                } catch (e: Exception) {
                    return false
                }
                val pt = Tab(popup, tab.priv)
                pt.desktop = tab.desktop
                setupWeb(pt)
                tabs.add(pt)
                switchTo(tabs.size - 1)
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                val idx = tabs.indexOfFirst { it.web === window }
                if (idx >= 0) closeTab(idx)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                val req = request ?: return
                runOnUiThread { askMediaPermission(req) }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (pendingMedia === request) pendingMedia = null
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                val cb = callback ?: return
                val o = origin ?: return
                runOnUiThread { askLocation(o, cb) }
            }
        }

        web.setOnLongClickListener {
            val r = web.hitTestResult
            val extra = r.extra
            when (r.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    if (extra != null) linkMenu(tab, extra, null)
                    true
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    if (extra != null) linkMenu(tab, null, extra)
                    true
                }
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val msg = Handler(Looper.getMainLooper()) { m ->
                        val link = m.data.getString("url")
                        val src = m.data.getString("src")
                        if (link != null || src != null) linkMenu(tab, link, src)
                        true
                    }.obtainMessage()
                    web.requestFocusNodeHref(msg)
                    true
                }
                else -> false
            }
        }

        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType, tab.priv)
        }
    }

    private fun has(p: String): Boolean =
        checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun askMediaPermission(req: PermissionRequest) {
        val cam = req.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        val mic = req.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        if (!cam && !mic) {
            req.deny()
            return
        }
        val originKey = req.origin.toString().trimEnd('/')
        if (cam && !mic) {
            when (getSitePermission(originKey, "camera")) {
                "allow" -> { grantMedia(req, true, false); return }
                "block" -> { req.deny(); return }
            }
        } else if (mic && !cam) {
            when (getSitePermission(originKey, "microphone")) {
                "allow" -> { grantMedia(req, false, true); return }
                "block" -> { req.deny(); return }
            }
        }
        val what = if (cam && mic) "camera and microphone" else if (cam) "camera" else "microphone"
        dlg()
            .setTitle("Allow " + what + "?")
            .setMessage(req.origin.host + " wants to use your " + what + ".")
            .setPositiveButton("Allow") { _, _ ->
                if (cam) setSitePermission(originKey, "camera", "allow")
                if (mic) setSitePermission(originKey, "microphone", "allow")
                grantMedia(req, cam, mic)
            }
            .setNegativeButton("Block") { _, _ ->
                if (cam) setSitePermission(originKey, "camera", "block")
                if (mic) setSitePermission(originKey, "microphone", "block")
                req.deny()
            }
            .setOnCancelListener { req.deny() }
            .show()
    }

    private fun grantMedia(req: PermissionRequest, cam: Boolean, mic: Boolean) {
        val needed = mutableListOf<String>()
        if (cam && !has(Manifest.permission.CAMERA)) needed.add(Manifest.permission.CAMERA)
        if (mic && !has(Manifest.permission.RECORD_AUDIO)) needed.add(Manifest.permission.RECORD_AUDIO)
        if (needed.isEmpty()) {
            finishMedia(req)
            return
        }
        pendingMedia?.let { if (it !== req) it.deny() }
        pendingMedia = req
        mediaPerms.launch(needed.toTypedArray())
    }

    private fun finishMedia(req: PermissionRequest) {
        val ok = mutableListOf<String>()
        for (r in req.resources) {
            if (r == PermissionRequest.RESOURCE_VIDEO_CAPTURE && has(Manifest.permission.CAMERA)) ok.add(r)
            if (r == PermissionRequest.RESOURCE_AUDIO_CAPTURE && has(Manifest.permission.RECORD_AUDIO)) ok.add(r)
        }
        if (ok.isEmpty()) req.deny() else req.grant(ok.toTypedArray())
    }

    private fun askLocation(origin: String, cb: GeolocationPermissions.Callback) {
        val key = origin.trimEnd('/')
        when (getSitePermission(key, "location")) {
            "allow" -> { cb.invoke(origin, true, false); return }
            "block" -> { cb.invoke(origin, false, false); return }
        }
        dlg()
            .setTitle("Allow location?")
            .setMessage(Uri.parse(origin).host.toString() + " wants to know your location.")
            .setPositiveButton("Allow") { _, _ ->
                setSitePermission(key, "location", "allow")
                if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                    cb.invoke(origin, true, false)
                } else {
                    pendingGeoCb?.invoke(pendingGeoOrigin ?: origin, false, false)
                    pendingGeoOrigin = origin
                    pendingGeoCb = cb
                    geoPerms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            }
            .setNegativeButton("Block") { _, _ -> cb.invoke(origin, false, false) }
            .setOnCancelListener { cb.invoke(origin, false, false) }
            .show()
    }

    private fun allEngines(): List<Pair<String, String>> = baseEngines

    private fun engineIconUrl(): String {
        val host = Uri.parse(searchBase()).host ?: return ""
        return "https://www.google.com/s2/favicons?sz=128&domain=" + Uri.encode(host)
    }

    private fun searchBase(): String {
        val saved = prefs.getString("search", null)
        return if (saved != null && allEngines().any { it.second == saved }) saved else allEngines()[0].second
    }

    private fun chooseEngine() {
        val list = allEngines()
        val idx = list.indexOfFirst { it.second == searchBase() }.coerceAtLeast(0)
        showChoiceSheet("Search engine", list.map { it.first }, idx) { i ->
            prefs.edit().putString("search", list[i].second).apply()
            toast(list[i].first)
        }
    }

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun siteIcons(): Boolean = prefs.getBoolean("icons", true)

    private fun homeHead(dark: Boolean, icons: Boolean = siteIcons()): String {
        val camSvg = """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z"/><circle cx="12" cy="13" r="4"/></svg>"""
        val micSvg = """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="23"/><line x1="8" y1="23" x2="16" y2="23"/></svg>"""
        val aiSvg = """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z"/><path d="M19 15l.9 2.1L22 18l-2.1.9L19 21l-.9-2.1L16 18l2.1-.9L19 15z"/></svg>"""
        val shieldSvg = """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>"""

        return "<!doctype html><html" + (if (dark) " class=\"dark\"" else "") + "><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>" + START_CSS + "</style></head><body>" +
            "<div class=\"brand\"><span class=\"logo\">" + LOGO_SVG + "</span><h1>beearo</h1></div>" +
            "<form class=\"sf\" onsubmit=\"return go()\">" +
            (if (icons) "<span class=\"sic sic-eng\"><img referrerpolicy=\"no-referrer\" src=\"" + esc(engineIconUrl()) + "\" onerror=\"this.parentElement.style.display='none'\"></span>" else "") +
            "<input id=\"q\" name=\"q\" placeholder=\"Search the web or type an address\" style=\"padding-left:" + (if (icons) "48px" else "20px") + "\" " +
            "autocomplete=\"off\" autocapitalize=\"off\" enterkeyhint=\"search\">" +
            "<span class=\"sic sic-cam\" role=\"button\" aria-label=\"Search by image\" onclick=\"location.href='rweb://photo'\">" + camSvg + "</span>" +
            "<span class=\"sic sic-mic\" role=\"button\" aria-label=\"Voice search\" onclick=\"location.href='rweb://voice'\">" + micSvg + "</span></form>" +
            "<div id=\"sugg\" class=\"sugg-box\"></div>" +
            "<div class=\"mode-row\"><span class=\"chip on\" id=\"c-web\" onclick=\"pick('web')\">Web</span>" +
            "<span class=\"chip\" id=\"c-img\" onclick=\"pick('img')\">Images</span>" +
            "<span class=\"chip\" id=\"c-vid\" onclick=\"pick('vid')\">Videos</span>" +
            "</div>" +
            "<div class=\"frow\"><a class=\"fpill\" href=\"https://duck.ai\">" + aiSvg + "<span>AI Chat</span></a>" +
            "<a class=\"fpill\" href=\"rweb://newprivate\">" + shieldSvg + "<span>Private Tab</span></a></div>"
    }

    private fun tileHtml(name: String, url: String, icons: Boolean): String {
        val host = Uri.parse(url).host ?: ""
        val sb = StringBuilder()
        sb.append("<a class=\"tile\" href=\"").append(esc(url)).append("\"><span class=\"ic\">").append(esc(name.trim().take(1).uppercase()))
        if (icons && host.isNotEmpty()) {
            val iconSrc = when {
                name.equals("Gmail", true) -> "https://ssl.gstatic.com/ui/v1/icons/mail/rfr/gmail.ico"
                name.equals("WhatsApp", true) -> "https://upload.wikimedia.org/wikipedia/commons/6/6b/WhatsApp.svg"
                else -> "https://www.google.com/s2/favicons?sz=128&domain=" + Uri.encode(host)
            }
            sb.append("<img referrerpolicy=\"no-referrer\" src=\"").append(esc(iconSrc)).append("\" onerror=\"this.style.display='none'\">")
        }
        sb.append("</span><span class=\"nm\">").append(esc(name.take(14))).append("</span></a>")
        return sb.toString()
    }

    private fun startHtml(): String {
        val icons = siteIcons()
        val sb = StringBuilder(homeHead(isDark(), icons))

        fun det(key: String): String =
            "<details data-sec=\"" + key + "\"" + (if (isSecOpen(key)) " open" else "") + " ontoggle=\"saveSec(this)\">"

        sb.append("<div class=\"sec s1\">").append(det("sec_top")).append("<summary class=\"nh\"><span>Top websites</span></summary><div class=\"hrow\">")
        for (t in topSites.take(12)) sb.append(tileHtml(t.first, t.second, icons))
        sb.append("</div></details></div>")

        val recents = recentSearches()
        if (recents.isNotEmpty()) {
            sb.append("<div class=\"sec s2\" id=\"recent\">").append(det("sec_recent")).append("<summary class=\"nh\"><span>Recent searches</span><a href=\"rweb://recent/clear\" onclick=\"event.stopPropagation()\">Clear</a></summary><div class=\"hrow\">")
            for (r in recents) {
                sb.append("<a class=\"rs\" href=\"rweb://s?k=web&amp;q=").append(Uri.encode(r)).append("\">").append(esc(r)).append("</a>")
            }
            sb.append("</div></details></div>")
        }

        val marks = loadList("bookmarks").take(30)
        sb.append("<div class=\"sec s3\">").append(det("sec_marks")).append("<summary class=\"nh\"><span>Bookmarks</span></summary>")
        if (marks.isEmpty()) {
            sb.append("<div class=\"hint\">Bookmark a page from the menu and it shows up here.</div>")
        } else {
            sb.append("<div class=\"hrow\">")
            for (b in marks) {
                val label = if (b.first.isBlank()) (Uri.parse(b.second).host ?: b.second) else b.first
                sb.append(tileHtml(label, b.second, icons))
            }
            sb.append("</div>")
        }
        sb.append("</details></div>")

        val vidFallback = det("sec_vids") + "<summary class=\"nh\"><span>Trending Videos</span></summary><div class=\"hint\">Loading top news videos...</div></details>"
        val newsFallback = det("news_open") + "<summary class=\"nh\"><span>Latest News</span></summary><div class=\"hint\">Loading aggregated news...</div></details>"
        sb.append("<div id=\"vids\" class=\"sec s4\">").append(vidHtml ?: vidFallback).append("</div>")
        sb.append("<div id=\"news\" class=\"sec s5\">").append(newsHtml ?: newsFallback).append("</div>")
        sb.append(searchScript()).append("</body></html>")
        return sb.toString()
    }

    private fun openDownloads() {
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (e: Exception) {
            toast("Can't open Downloads")
        }
    }

    private fun copyLink() {
        val u = currentOrNull()?.url ?: return
        if (u.isEmpty()) {
            toast("Open a page first")
            return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", u))
        toast("Link copied")
    }

    private fun findInPage() {
        val web = currentOrNull()?.web ?: return
        val input = EditText(this)
        input.setSingleLine()
        input.hint = "Find in page"
        val dlg = dlg()
            .setTitle("Find in page")
            .setView(input)
            .setPositiveButton("Find", null)
            .setNeutralButton("Next", null)
            .setNegativeButton("Close", null)
            .create()
        dlg.setOnDismissListener {
            web.clearMatches()
            web.setFindListener(null)
        }
        dlg.show()
        web.setFindListener { active, total, _ ->
            dlg.setTitle(if (total == 0) "No matches" else "Match " + (active + 1) + " of " + total)
        }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { web.findAllAsync(input.text.toString()) }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { web.findNext(true) }
    }

    private fun cancelFileChooser() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
    }

    private fun startPicker(intent: Intent) {
        try {
            filePicker.launch(intent)
        } catch (e: Exception) {
            cancelFileChooser()
            toast("Can't open the picker")
        }
    }

    private fun chooseFiles(p: WebChromeClient.FileChooserParams) {
        val types = p.acceptTypes.filter { it.isNotBlank() }
        val hasImages = types.any { it.startsWith("image/") }
        val imagesOnly = hasImages && types.all { it.startsWith("image/") }
        val multiple = p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        if (p.isCaptureEnabled && hasImages) {
            launchCamera()
        } else if (imagesOnly) {
            launchPhotos(multiple)
        } else if (hasImages) {
            dlg()
                .setTitle("Attach")
                .setItems(arrayOf("Photos", "Camera", "Files")) { _, i ->
                    when (i) {
                        0 -> launchPhotos(multiple)
                        1 -> launchCamera()
                        else -> startPicker(p.createIntent())
                    }
                }
                .setOnCancelListener { cancelFileChooser() }
                .show()
        } else {
            startPicker(p.createIntent())
        }
    }

    private fun launchPhotos(multiple: Boolean) {
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            val pick = Intent(MediaStore.ACTION_PICK_IMAGES)
            if (multiple) pick.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 10)
            pick
        } else {
            val get = Intent(Intent.ACTION_GET_CONTENT)
            get.addCategory(Intent.CATEGORY_OPENABLE)
            get.type = "image/*"
            if (multiple) get.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            get
        }
        startPicker(intent)
    }

    private fun launchCamera() {
        if (!has(Manifest.permission.CAMERA)) {
            cameraPerm.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            val values = ContentValues()
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "beearo_" + System.currentTimeMillis() + ".jpg")
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                cancelFileChooser()
                toast("Can't start the camera")
                return
            }
            cameraUri = uri
            cameraShot.launch(uri)
        } catch (e: Exception) {
            cancelFileChooser()
            toast("Can't start the camera")
        }
    }

    private fun privateHtml(): String =
        homeHead(true, siteIcons()) +
            "<div class=\"sec\" style=\"text-align:center;color:#9CA3AF;font-size:14px;line-height:1.5;padding:0 24px\">" +
            "<b style=\"color:#38BDF8\">Private tab</b><br>History, cookies and site data from private tabs are deleted when you close the last private tab.<br>" +
            "Bookmarks can't be saved from private tabs. Downloads from private tabs are deleted when you close the last private tab.</div>" +
            searchScript() + "</body></html>"

    private fun homeThemeMode(): String = prefs.getString("home_theme", "system") ?: "system"

    private fun isDark(): Boolean = when (homeThemeMode()) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun reloadStartIfShown() {
        val t = currentOrNull() ?: return
        if (t.url.isEmpty() && !t.priv) loadStart(t.web)
    }

    private fun toggleHomeTheme() {
        val next = when (homeThemeMode()) {
            "system" -> "light"
            "light" -> "dark"
            else -> "system"
        }
        prefs.edit().putString("home_theme", next).apply()
        reloadStartIfShown()
        toast("Homepage: " + next)
    }

    private fun toggleIcons() {
        val on = !siteIcons()
        prefs.edit().putBoolean("icons", on).apply()
        reloadStartIfShown()
        toast(if (on) "Site icons on" else "Site icons off")
    }

    private val secKeys = setOf("sec_top", "sec_recent", "sec_marks", "sec_vids", "news_open")

    private fun isSecOpen(key: String): Boolean = prefs.getBoolean(key, key != "sec_vids" && key != "news_open")

    private fun setSecOpen(key: String, open: Boolean) {
        prefs.edit().putBoolean(key, open).apply()
        if (key == "news_open") {
            val items = newsItems
            if (items != null) {
                val html = buildNews(newsName, items)
                if (html.isNotEmpty()) newsHtml = html
            }
        } else if (key == "sec_vids") {
            val html = vidHtml
            if (!html.isNullOrEmpty()) {
                vidHtml = Regex("(<details data-sec=\"sec_vids\")( open)?")
                    .replaceFirst(html, "\$1" + (if (open) " open" else ""))
            }
        }
    }

    private fun toggleNewsFold() {
        val open = !isSecOpen("news_open")
        setSecOpen("news_open", open)
        reloadStartIfShown()
        toast(if (open) "News expanded" else "News collapsed")
    }

    private fun toggleThirdPartyCookies() {
        val on = !thirdPartyCookies()
        prefs.edit().putBoolean("tpc", on).apply()
        for (t in tabs) {
            if (!t.priv) CookieManager.getInstance().setAcceptThirdPartyCookies(t.web, on)
        }
        toast(if (on) "Third-party cookies allowed" else "Third-party cookies blocked")
    }

    private fun wipePrivate(retries: Int = 3) {
        synchronized(privateRecents) { privateRecents.clear() }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE)
            }
        } catch (e: Exception) {
            if (retries > 0 && !isFinishing) {
                Handler(Looper.getMainLooper()).postDelayed({ wipePrivate(retries - 1) }, 500)
            }
        }
    }

    private fun secureImage(u: String): String =
        if (u.startsWith("http://")) "https://" + u.removePrefix("http://") else u

    private fun mergeRoundRobin(
        results: Map<Int, List<Triple<String, String, String>>>,
        cap: Int
    ): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        val seenLinks = HashSet<String>()
        val seenTitles = HashSet<String>()
        val keys = results.keys.sorted()
        var round = 0
        var any = true
        while (any && out.size < cap) {
            any = false
            for (k in keys) {
                val l = results[k] ?: continue
                if (round >= l.size) continue
                any = true
                val t = l[round]
                val titleKey = wordRe.findAll(t.first.lowercase()).joinToString("") { it.value }
                if (!seenLinks.add(t.second) || !seenTitles.add(titleKey)) continue
                out.add(t)
                if (out.size >= cap) break
            }
            round++
        }
        return out
    }

    private fun buildVideos(items: List<Triple<String, String, String>>): String {
        val readSet = getReadArticles()
        val sorted = items
            .filter { !readSet.contains(it.second) && it.third.startsWith("http") }
            .sortedByDescending { getClickCount(it.second) + getRelevanceScore(it.first) * 3 }
            .take(VIDEO_RENDER)
        if (sorted.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("<details data-sec=\"sec_vids\"").append(if (isSecOpen("sec_vids")) " open" else "").append(" ontoggle=\"saveSec(this)\"><summary class=\"nh\"><span>Trending Videos</span></summary>")
        sb.append(getCategoryChipsHtml("vids"))
        sb.append("<div class=\"vrow\">")
        for ((idx, v) in sorted.withIndex()) {
            rememberTitle(v.second, v.first)
            sb.append("<a class=\"vc\" data-cat=\"").append(getCategories(v.first, v.second))
            if (idx >= VIDEO_INITIAL) sb.append("\" data-late=\"1\" style=\"display:none")
            sb.append("\" href=\"").append(esc(v.second)).append("\">")
                .append("<div class=\"vt\"><img loading=\"lazy\" referrerpolicy=\"no-referrer\" src=\"").append(esc(secureImage(v.third)))
                .append("\" onerror=\"var c=this.closest('.vc');if(c)c.remove()\">")
                .append("<span class=\"vp\"></span></div><div class=\"vn\">").append(esc(v.first)).append("</div></a>")
        }
        sb.append("</div></details>")
        return sb.toString()
    }

    private fun injectVideos(web: WebView, html: String) {
        web.evaluateJavascript(
            "(function(){_secReady=false;var e=document.getElementById('vids');if(e){e.innerHTML=" + JSONObject.quote(html) + ";}setTimeout(function(){_secReady=true;},80);})()",
            null
        )
    }

    private fun fetchVideosForChannel(feedUrl: String, limit: Int = 3): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val conn = URL(upgradeHttps(feedUrl)).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) beearo")
        try {
            val parser = Xml.newPullParser()
            parser.setInput(conn.inputStream, null)
            var inEntry = false
            var title = ""
            var link = ""
            var videoId = ""
            var thumbnail = ""
            var tag = ""
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT && out.size < limit) {
                if (ev == XmlPullParser.START_TAG) {
                    tag = parser.name
                    if (tag == "entry") {
                        inEntry = true
                        title = ""
                        link = ""
                        videoId = ""
                        thumbnail = ""
                    } else if (inEntry && tag == "link") {
                        val rel = parser.getAttributeValue(null, "rel")
                        val href = parser.getAttributeValue(null, "href")
                        if (href != null && link.isEmpty() && (rel == null || rel == "alternate" || rel == "")) {
                            link = href
                        }
                    } else if (inEntry && (tag == "thumbnail" || tag == "media:thumbnail")) {
                        val u = parser.getAttributeValue(null, "url")
                        if (!u.isNullOrEmpty()) thumbnail = u
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    if (inEntry) {
                        if (tag == "title") title += parser.text
                        else if (tag == "link" && link.isEmpty()) link += parser.text
                        else if (tag == "videoId" || tag.endsWith("videoId")) videoId += parser.text
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    if (parser.name == "entry") {
                        inEntry = false
                        val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
                        var cleanLink = link.trim()
                        videoId = videoId.trim()
                        if (videoId.isEmpty() && cleanLink.contains("v=")) {
                            videoId = cleanLink.substringAfter("v=").substringBefore("&")
                        } else if (videoId.isEmpty() && cleanLink.contains("youtu.be/")) {
                            videoId = cleanLink.substringAfter("youtu.be/").substringBefore("?")
                        }
                        if (videoId.isNotEmpty() && cleanTitle.isNotBlank()) {
                            if (cleanLink.isEmpty()) cleanLink = "https://www.youtube.com/watch?v=$videoId"
                            if (!thumbnail.startsWith("http")) thumbnail = "https://img.youtube.com/vi/$videoId/hqdefault.jpg"
                            out.add(Triple(cleanTitle, cleanLink, thumbnail))
                        }
                    }
                    tag = ""
                }
                ev = parser.next()
            }
        } finally {
            conn.disconnect()
        }
        return out
    }

    private fun refreshVideos() {
        if (vidLoading) return
        vidLoading = true
        Thread {
            var merged: List<Triple<String, String, String>> = emptyList()
            try {
                val feeds = topVideoFeeds + getCustomFeeds("custom_video_feeds")
                val pool = Executors.newFixedThreadPool(16)
                val results = ConcurrentHashMap<Int, List<Triple<String, String, String>>>()
                val latch = CountDownLatch(feeds.size)
                for ((i, f) in feeds.withIndex()) {
                    pool.execute {
                        try {
                            val got = fetchVideosForChannel(f.second)
                            noteSourceCategory(f.first, got)
                            results.put(i, got)
                        } catch (e: Exception) {
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await(15, TimeUnit.SECONDS)
                pool.shutdownNow()
                merged = mergeRoundRobin(HashMap(results), POOL_SIZE)
            } catch (e: Exception) {
            }
            val finalList = merged
            runOnUiThread {
                vidLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val html = buildVideos(finalList)
                if (html.isNotEmpty()) {
                    vidHtml = html
                    vidTime = System.currentTimeMillis()
                    saveFeedCache("vids_cache_v2.json", html)
                    for (t in tabs) {
                        if (!t.priv && t.url.isEmpty()) injectVideos(t.web, html)
                    }
                }
            }
        }.start()
    }

    private fun fetchNews(feed: String, limit: Int = 6): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val conn = URL(upgradeHttps(feed)).openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) beearo")
        try {
            val parser = Xml.newPullParser()
            parser.setInput(conn.inputStream, null)
            var inItem = false
            var title = ""
            var link = ""
            var image = ""
            var desc = ""
            var tag = ""
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT && out.size < limit) {
                if (ev == XmlPullParser.START_TAG) {
                    tag = parser.name
                    if (tag == "item" || tag == "entry") {
                        inItem = true
                        title = ""
                        link = ""
                        image = ""
                        desc = ""
                    } else if (inItem && tag == "link") {
                        val rel = parser.getAttributeValue(null, "rel")
                        val href = parser.getAttributeValue(null, "href")
                        if (href != null && link.isEmpty() && (rel == null || rel == "alternate")) link = href
                    } else if (inItem && (tag == "media:thumbnail" || tag == "media:content" || tag == "enclosure")) {
                        val u = parser.getAttributeValue(null, "url")
                        val type = parser.getAttributeValue(null, "type") ?: ""
                        val medium = parser.getAttributeValue(null, "medium") ?: ""
                        val cleanImgUrl = u?.let { unescapeHtmlEntities(it) }
                        if (!cleanImgUrl.isNullOrEmpty() && image.isEmpty() && (tag == "media:thumbnail" || type.startsWith("image") || medium == "image" ||
                                (tag == "media:content" && type.isEmpty() && medium.isEmpty()))
                        ) {
                            image = cleanImgUrl
                        }
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    if (inItem) {
                        if (tag == "title") title += parser.text
                        else if (tag == "link" && link.isEmpty()) link += parser.text
                        else if (tag == "description" || tag == "content:encoded" || tag == "summary" || tag == "content") desc += parser.text
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    if (parser.name == "item" || parser.name == "entry") {
                        inItem = false
                        val l = link.trim()
                        val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
                        if (cleanTitle.isNotBlank() && (l.startsWith("https://") || l.startsWith("http://"))) {
                            var pic = image.trim()
                            if (pic.isEmpty() && desc.isNotEmpty()) pic = firstImageIn(desc)
                            out.add(Triple(cleanTitle, l, pic))
                        }
                    }
                    tag = ""
                }
                ev = parser.next()
            }
        } finally {
            conn.disconnect()
        }
        return out
    }

    private fun buildNews(name: String, items: List<Triple<String, String, String>>): String {
        val open = isSecOpen("news_open")
        val readSet = getReadArticles()
        val sorted = items
            .filter { !readSet.contains(it.second) }
            .sortedByDescending { getClickCount(it.second) + getRelevanceScore(it.first) * 3 }

        val cards = StringBuilder()
        var shown = 0
        for (n in sorted) {
            if (shown >= NEWS_RENDER) break
            var pic = n.third
            var isVideo = false
            synchronized(ogCache) {
                if (!pic.startsWith("http")) pic = ogCache[n.second] ?: ""
                isVideo = ogVideo.contains(n.second)
            }
            if (!pic.startsWith("http") || isVideo) continue
            pic = secureImage(pic)

            val late = shown >= NEWS_INITIAL // built, but only shown when a sub-category matches it
            shown++
            rememberTitle(n.second, n.first)
            val broken = "var c=this.closest('.nw');if(c)c.remove()"
            cards.append("<a class=\"nw\" data-cat=\"").append(getCategories(n.first, n.second))
            if (late) cards.append("\" data-late=\"1\" style=\"display:none")
            cards.append("\" href=\"").append(esc(n.second)).append("\">")
            cards.append("<img class=\"ni\" loading=\"lazy\" referrerpolicy=\"no-referrer\" src=\"").append(esc(pic)).append("\" onerror=\"").append(broken).append("\">")
            cards.append("<span class=\"nt\">").append(esc(n.first)).append("</span></a>")
        }
        if (shown == 0) return ""

        val sb = StringBuilder()
        sb.append("<details class=\"nd\" data-sec=\"news_open\"").append(if (open) " open" else "").append(" ontoggle=\"saveSec(this)\">")
        sb.append("<summary class=\"nh\"><span>Latest News</span></summary>")
        sb.append(getCategoryChipsHtml("news"))
        sb.append("<div class=\"vrow\">").append(cards).append("</div>")
        sb.append("</details>")
        return sb.toString()
    }

    private fun injectNews(web: WebView, html: String) {
        web.evaluateJavascript(
            "(function(){_secReady=false;var e=document.getElementById('news');if(e){e.innerHTML=" + JSONObject.quote(html) + ";}setTimeout(function(){_secReady=true;},80);})()",
            null
        )
    }

    private fun publishNews(items: List<Triple<String, String, String>>) {
        val html = buildNews(newsName, items)
        if (html.isEmpty()) return
        newsHtml = html
        newsTime = System.currentTimeMillis()
        saveFeedCache("news_cache_v3.json", html)
        for (t in tabs) {
            if (!t.priv && t.url.isEmpty()) injectNews(t.web, html)
        }
    }

    private fun refreshNews() {
        if (newsLoading) return
        newsLoading = true
        Thread {
            var merged: List<Triple<String, String, String>> = emptyList()
            try {
                val feeds = topNewsFeeds + getCustomFeeds("custom_news_feeds")
                val pool = Executors.newFixedThreadPool(16)
                val results = ConcurrentHashMap<Int, List<Triple<String, String, String>>>()
                val latch = CountDownLatch(feeds.size)
                for ((i, f) in feeds.withIndex()) {
                    pool.execute {
                        try {
                            val got = fetchNews(f.second, 6)
                            noteSourceCategory(f.first, got)
                            results.put(i, got)
                        } catch (e: Exception) {
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await(12, TimeUnit.SECONDS)
                pool.shutdownNow()
                merged = mergeRoundRobin(HashMap(results), POOL_SIZE)
            } catch (e: Exception) {
            }
            val finalList = merged
            runOnUiThread {
                newsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (finalList.isNotEmpty()) {
                    newsItems = finalList
                    newsName = "Top News Websites"
                    publishNews(finalList)
                    enrichNews(finalList, newsName)
                }
            }
        }.start()
    }

    private fun setFullscreenMode(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = window.insetsController
            if (c != null) {
                if (on) {
                    c.hide(WindowInsets.Type.systemBars())
                    c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    c.show(WindowInsets.Type.systemBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
        if (!on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        fullscreenHolder.removeView(v)
        fullscreenHolder.visibility = View.GONE
        customView = null
        customCb?.onCustomViewHidden()
        customCb = null
        setFullscreenMode(false)
    }

    private fun isHttp(u: String): Boolean = u.startsWith("http://") || u.startsWith("https://")

    private fun copyText(t: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("text", t))
        toast("Copied")
    }

    private fun shareText(t: String) {
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_TEXT, t)
        try {
            startActivity(Intent.createChooser(send, "Share"))
        } catch (e: Exception) {
            toast("No app can share this")
        }
    }

    private fun linkMenu(tab: Tab, link: String?, image: String?) {
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        if (link != null) {
            if (isHttp(link)) {
                labels.add("Open in new tab")
                actions.add { newTab(link, tab.priv) }
            }
            labels.add("Copy link")
            actions.add { copyText(link) }
            if (isHttp(link)) {
                labels.add("Share link")
                actions.add { shareText(link) }
            }
        }
        if (image != null && isHttp(image)) {
            labels.add("Open image in new tab")
            actions.add { newTab(image, tab.priv) }
            labels.add("Download image")
            actions.add { startDownload(image, null, null, null, tab.priv) }
            labels.add("Copy image address")
            actions.add { copyText(image) }
        }
        if (labels.isEmpty()) return
        dlg()
            .setTitle((link ?: image ?: "").take(60))
            .setItems(labels.toTypedArray()) { _, i -> actions[i]() }
            .show()
    }

    private fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, priv: Boolean) {
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val req = DownloadManager.Request(Uri.parse(url))
            if (mimeType != null) req.setMimeType(mimeType)
            req.addRequestHeader("User-Agent", userAgent ?: mobileUa)
            val referer = currentOrNull()?.url
            if (referer != null && isHttp(referer)) req.addRequestHeader("Referer", referer)
            val cm: CookieManager = if (priv) {
                ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE).cookieManager
            } else {
                CookieManager.getInstance()
            }
            cm.getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            req.setTitle(name)
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (priv) {
                req.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, name)
            } else {
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            val id = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            if (priv) {
                val set = (prefs.getStringSet("priv_dl", emptySet()) ?: emptySet()).toMutableSet()
                set.add(id.toString())
                prefs.edit().putStringSet("priv_dl", set).apply()
            }
            toast(if (priv) "Downloading " + name + " (deleted when private tabs close)" else "Downloading " + name)
        } catch (e: Exception) {
            toast("Download failed")
        }
    }

    private fun confirm(title: String, msg: String, action: () -> Unit) {
        dlg()
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("Clear") { _, _ -> action() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun privateIdSet(): Set<String> = prefs.getStringSet("priv_dl", emptySet()) ?: emptySet()

    private fun showBookmarks() {
        val screenH = resources.displayMetrics.heightPixels
        val (d, box) = newSheet((screenH * 0.7).toInt())
        sheetHandle(box)
        val title = TextView(this)
        title.text = "Bookmarks"
        title.textSize = 16f
        title.setTextColor(INK)
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.setPadding(dp(4), dp(4), dp(4), dp(10))
        box.addView(title)

        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun render() {
            val items = loadList("bookmarks")
            list.removeAllViews()
            title.text = if (items.isEmpty()) "Bookmarks" else "Bookmarks (" + items.size + ")"
            if (items.isEmpty()) {
                val empty = TextView(this)
                empty.text = "No bookmarks yet"
                empty.textSize = 14f
                empty.setTextColor(MUTE)
                empty.gravity = Gravity.CENTER
                empty.setPadding(0, dp(40), 0, dp(40))
                list.addView(empty)
                return
            }
            for (item in items) {
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                list.addView(bookmarkRow(item, d) { render() }, lp)
            }
        }
        render()
        d.show()
    }

    private fun bookmarkRow(item: Pair<String, String>, sheet: Dialog, onChanged: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = surfaceDrawable(BAR, 16f)
        row.setPadding(dp(12), dp(10), dp(4), dp(10))
        row.setOnClickListener {
            sheet.dismiss()
            currentOrNull()?.let { navigate(it, item.second) }
        }
        row.setOnLongClickListener {
            dlg()
                .setTitle((if (item.first.isBlank()) item.second else item.first).take(40))
                .setItems(arrayOf("Open", "Open in new tab", "Copy link", "Delete")) { _, which ->
                    when (which) {
                        0 -> {
                            sheet.dismiss()
                            currentOrNull()?.let { navigate(it, item.second) }
                        }
                        1 -> {
                            sheet.dismiss()
                            newTab(item.second)
                        }
                        2 -> copyText(item.second)
                        3 -> {
                            val l = loadList("bookmarks")
                            l.removeAll { it.second == item.second }
                            saveList("bookmarks", l)
                            reloadStartIfShown()
                            onChanged()
                            toast("Bookmark deleted")
                        }
                    }
                }
                .show()
            true
        }

        val host = Uri.parse(item.second).host?.removePrefix("www.") ?: ""
        val label = if (item.first.isBlank()) host.ifEmpty { item.second } else item.first

        val badge = TextView(this)
        badge.gravity = Gravity.CENTER
        badge.textSize = 15f
        badge.setTypeface(badge.typeface, Typeface.BOLD)
        badge.setTextColor(SKY)
        badge.background = surfaceDrawable(BG, 999f, SKY_GLOW, 1)
        badge.text = label.trim().take(1).uppercase().ifEmpty { "★" }
        row.addView(badge, LinearLayout.LayoutParams(dp(42), dp(42)))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, dp(8), 0)
        val name = TextView(this)
        name.text = label
        name.textSize = 14f
        name.setTextColor(INK)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        val sub = TextView(this)
        sub.text = host.ifEmpty { item.second }
        sub.textSize = 12f
        sub.setTextColor(MUTE)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        col.addView(name)
        col.addView(sub)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val x = icon("close", INK)
        x.setPadding(dp(12), dp(12), dp(12), dp(12))
        x.contentDescription = "Delete bookmark"
        x.background = ripple()
        x.setOnClickListener {
            dlg()
                .setTitle("Delete this bookmark?")
                .setMessage(label)
                .setPositiveButton("Delete") { _, _ ->
                    val l = loadList("bookmarks")
                    l.removeAll { it.second == item.second }
                    saveList("bookmarks", l)
                    reloadStartIfShown()
                    onChanged()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
        return row
    }

    private fun matchesDownloadCategory(item: DownloadItem, category: String): Boolean {
        if (category == "All") return true
        val ext = item.title.substringAfterLast('.', "").lowercase()
        return when (category) {
            "Images" -> ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
            "Videos" -> ext in setOf("mp4", "mkv", "webm", "3gp", "avi", "mov")
            "Docs" -> ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf")
            "APKs" -> ext == "apk"
            else -> true
        }
    }

    private fun showDownloads() {
        val wantPrivate = currentOrNull()?.priv == true
        val screenH = resources.displayMetrics.heightPixels
        val (d, box) = newSheet((screenH * 0.74).toInt())
        sheetHandle(box)
        val title = TextView(this)
        title.text = if (wantPrivate) "Private downloads" else "Downloads"
        title.textSize = 16f
        title.setTextColor(INK)
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.setPadding(dp(4), dp(4), dp(4), dp(8))
        box.addView(title)

        var activeCat = "All"
        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipRow.setPadding(0, 0, 0, dp(10))
        val cats = listOf("All", "Images", "Videos", "Docs", "APKs")
        val chipViews = mutableListOf<TextView>()

        lateinit var renderFn: () -> Boolean
        for (cat in cats) {
            val chip = TextView(this)
            chip.text = cat
            chip.textSize = 12f
            chip.setTypeface(chip.typeface, if (cat == activeCat) Typeface.BOLD else Typeface.NORMAL)
            chip.setPadding(dp(14), dp(6), dp(14), dp(6))
            chip.setOnClickListener {
                activeCat = cat
                for ((idx, cv) in chipViews.withIndex()) {
                    val on = cats[idx] == activeCat
                    cv.background = surfaceDrawable(
                        if (on) ROYAL else BAR,
                        999f,
                        if (on) SKY else HAIRLINE,
                        1
                    )
                    cv.setTextColor(if (on) Color.WHITE else MUTE)
                    cv.setTypeface(cv.typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
                }
                renderFn()
            }
            val on = cat == activeCat
            chip.background = surfaceDrawable(if (on) ROYAL else BAR, 999f, if (on) SKY else HAIRLINE, 1)
            chip.setTextColor(if (on) Color.WHITE else MUTE)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = dp(6)
            chipRow.addView(chip, lp)
            chipViews.add(chip)
        }
        box.addView(chipRow)

        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun render(): Boolean {
            val allItems = Downloads.query(this, privateIdSet(), wantPrivate)
            val items = allItems.filter { matchesDownloadCategory(it, activeCat) }
            list.removeAllViews()
            if (items.isEmpty()) {
                val empty = TextView(this)
                empty.text = if (activeCat == "All") "No downloads yet" else "No $activeCat downloads"
                empty.textSize = 14f
                empty.setTextColor(MUTE)
                empty.gravity = Gravity.CENTER
                empty.setPadding(0, dp(40), 0, dp(40))
                list.addView(empty)
                return allItems.any { it.running }
            }
            for (item in items) {
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                list.addView(downloadRow(item) { render() }, lp)
            }
            return allItems.any { it.running }
        }
        renderFn = ::render

        val tick = object : Runnable {
            override fun run() {
                if (render() && d.isShowing) handler.postDelayed(this, 1000)
            }
        }
        d.setOnDismissListener { handler.removeCallbacks(tick) }
        d.show()
        handler.post(tick)
    }

    private fun downloadRow(item: DownloadItem, onChanged: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = surfaceDrawable(BAR, 16f)
        row.setPadding(dp(12), dp(10), dp(4), dp(10))
        row.setOnClickListener {
            if (item.done) {
                if (!Downloads.open(this, item.id)) toast("No app can open this file")
            }
        }

        val badge = TextView(this)
        badge.gravity = Gravity.CENTER
        badge.textSize = 11f
        badge.setTypeface(badge.typeface, Typeface.BOLD)
        badge.setTextColor(SKY)
        badge.background = surfaceDrawable(BG, 999f, SKY_GLOW, 1)
        val ext = item.title.substringAfterLast('.', "").take(4).uppercase()
        badge.text = if (ext.isEmpty()) "FILE" else ext
        row.addView(badge, LinearLayout.LayoutParams(dp(42), dp(42)))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, dp(8), 0)
        val name = TextView(this)
        name.text = item.title
        name.textSize = 14f
        name.setTextColor(INK)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        val sub = TextView(this)
        sub.text = Downloads.describe(item)
        sub.textSize = 12f
        sub.setTextColor(if (item.status == DownloadManager.STATUS_FAILED) Color.parseColor("#F87171") else MUTE)
        col.addView(name)
        col.addView(sub)
        if (item.running && item.total > 0) {
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            bar.max = 100
            bar.progress = item.percent
            bar.progressTintList = ColorStateList.valueOf(SKY)
            val barLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
            barLp.topMargin = dp(6)
            col.addView(bar, barLp)
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val x = icon("close", INK)
        x.setPadding(dp(12), dp(12), dp(12), dp(12))
        x.contentDescription = if (item.running) "Cancel download" else "Delete download"
        x.background = ripple()
        x.setOnClickListener {
            if (item.running) {
                Downloads.remove(this, item.id)
                onChanged()
            } else {
                dlg()
                    .setTitle("Delete this file?")
                    .setMessage(item.title)
                    .setPositiveButton("Delete") { _, _ ->
                        Downloads.remove(this, item.id)
                        onChanged()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
        return row
    }

    private val ogCache = object : LinkedHashMap<String, String>(1000, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 1000
    }

    private val ogVideo = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            if (size >= 1000) {
                val it = iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            return super.add(element)
        }
    }

    private fun unescapeHtmlEntities(raw: String): String =
        raw.replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .trim()

    private fun firstImageIn(html: String): String {
        val m = Regex("<img[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html) ?: return ""
        var u = unescapeHtmlEntities(m.groupValues[1])
        if (u.startsWith("//")) u = "https:" + u
        return if (isHttp(u)) u else ""
    }

    private fun metaContent(html: String, key: String): String? {
        val keyRe = Regex("(?:property|name)\\s*=\\s*[\"']" + Regex.escape(key) + "[\"']", RegexOption.IGNORE_CASE)
        val contentRe = Regex("content\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
        for (m in Regex("<meta\\s[^>]*>", RegexOption.IGNORE_CASE).findAll(html)) {
            val t = m.value
            if (!keyRe.containsMatchIn(t)) continue
            val c = contentRe.find(t) ?: continue
            val v = c.groupValues[1].replace("&amp;", "&").trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    private fun fetchMeta(articleUrl: String): Pair<String, Boolean> {
        val base = upgradeHttps(articleUrl)
        val conn = URL(base).openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        conn.setRequestProperty("User-Agent", mobileUa)
        try {
            val stream = conn.inputStream
            val buf = ByteArray(160 * 1024)
            var n = 0
            while (n < buf.size) {
                val r = stream.read(buf, n, buf.size - n)
                if (r <= 0) break
                n += r
            }
            val html = String(buf, 0, n, Charsets.UTF_8)
            var img = metaContent(html, "og:image") ?: metaContent(html, "twitter:image") ?: ""
            if (img.startsWith("//")) img = "https:" + img
            else if (img.startsWith("/")) img = try { URL(URL(base), img).toString() } catch (e: Exception) { "" }
            if (!isHttp(img)) img = ""
            val video = metaContent(html, "og:video") != null ||
                metaContent(html, "og:video:url") != null ||
                (metaContent(html, "og:type") ?: "").startsWith("video")
            return Pair(img, video)
        } finally {
            conn.disconnect()
        }
    }

    private fun enrichNews(items: List<Triple<String, String, String>>, name: String) {
        val readSet = getReadArticles()
        val todo = items.filter {
            it.third.isEmpty() && isHttp(it.second) && !readSet.contains(it.second) &&
                synchronized(ogCache) { !ogCache.containsKey(it.second) }
        }.take(40)
        if (todo.isEmpty()) return
        Thread {
            val pool = Executors.newFixedThreadPool(6)
            val latch = CountDownLatch(todo.size)
            for (item in todo) {
                pool.execute {
                    try {
                        val m = fetchMeta(item.second)
                        synchronized(ogCache) {
                            ogCache[item.second] = m.first
                            if (m.second) ogVideo.add(item.second)
                        }
                    } catch (e: Exception) {
                        synchronized(ogCache) { ogCache[item.second] = "" }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await(8, TimeUnit.SECONDS)
            pool.shutdownNow()
            runOnUiThread {
                if (isFinishing || isDestroyed || newsItems !== items) return@runOnUiThread
                publishNews(items)
            }
        }.start()
    }

    private fun suggestReader(): Boolean = prefs.getBoolean("reader_suggest", true)

    private fun hideReaderOffer() {
        readerOfferView?.let { v -> (v.parent as? ViewGroup)?.removeView(v) }
        readerOfferView = null
    }

    /** Quietly checks whether the page looks like an article and, if so, offers reading mode once. */
    private fun checkReaderAvailable(tab: Tab, urlAtFinish: String) {
        if (isFinishing || isDestroyed) return
        if (tabs.getOrNull(cur) !== tab || tab.readerUrl != null || tab.url != urlAtFinish) return
        if (tab.readerOfferedFor == urlAtFinish) return
        tab.web.evaluateJavascript(ReaderMode.DETECT_JS) { result ->
            if (result == "true" && tabs.getOrNull(cur) === tab && tab.url == urlAtFinish && tab.readerUrl == null) {
                tab.readerOfferedFor = urlAtFinish
                showReaderOffer()
            }
        }
    }

    private fun showReaderOffer() {
        hideReaderOffer()
        val pill = LinearLayout(this)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.background = surfaceDrawable(BAR, 999f, SKY, 1)
        pill.elevation = dp(10).toFloat()
        pill.setPadding(dp(16), dp(6), dp(6), dp(6))
        val label = TextView(this)
        label.text = "Reading mode available"
        label.textSize = 14f
        label.setTextColor(INK)
        pill.addView(label)
        val open = pillButton("Open", true) {
            hideReaderOffer()
            toggleReader()
        }.apply {
            textSize = 12f
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        val openLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        openLp.leftMargin = dp(12)
        pill.addView(open, openLp)
        val close = TextView(this)
        close.text = "\u2715"
        close.textSize = 14f
        close.setTextColor(MUTE)
        close.contentDescription = "Dismiss"
        close.setPadding(dp(12), dp(8), dp(12), dp(8))
        close.setOnClickListener { hideReaderOffer() }
        pill.addView(close)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )
        lp.bottomMargin = dp(16)
        content.addView(pill, lp)
        readerOfferView = pill
        handler.postDelayed({ if (readerOfferView === pill) hideReaderOffer() }, 10000)
    }

    private fun toggleReader() {
        val t = currentOrNull() ?: return
        val original = t.readerUrl
        if (original != null) {
            t.readerUrl = null
            t.web.loadUrl(original)
            return
        }
        if (!isHttp(t.url)) {
            toast("Open an article first")
            return
        }
        val pageUrl = t.url
        t.web.evaluateJavascript(ReaderMode.EXTRACT_JS) { raw ->
            val text = try {
                JSONTokener(raw ?: "null").nextValue() as? String
            } catch (e: Exception) {
                null
            }
            val obj = try {
                if (text != null) JSONObject(text) else null
            } catch (e: Exception) {
                null
            }
            if (obj == null || !obj.optBoolean("ok")) {
                toast("Couldn't find an article on this page")
            } else {
                t.readerUrl = pageUrl
                val html = ReaderMode.page(obj.optString("title"), obj.optString("site"), obj.optString("html"))
                if (!t.priv) saveOfflineArticle(pageUrl, obj.optString("title"), obj.optString("html"))
                t.web.loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", pageUrl)
            }
        }
    }

    private fun trimOfflineCache() {
        try {
            filesDir.listFiles()
                ?.filter { it.name.startsWith("offline_") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(100)
                ?.forEach { it.delete() }
        } catch (e: Exception) {
        }
    }

    private fun saveOfflineArticle(url: String, title: String, contentHtml: String) {
        runIo {
            try {
                val file = File(filesDir, "offline_" + url.hashCode() + ".html")
                val fullDoc = ReaderMode.page(title, "", contentHtml)
                file.writeText(fullDoc)
                trimOfflineCache()
            } catch (e: Exception) {
            }
        }
    }

    private fun getOfflineArticle(url: String): String? {
        try {
            val file = File(filesDir, "offline_" + url.hashCode() + ".html")
            if (file.exists()) return file.readText()
        } catch (e: Exception) {
        }
        return null
    }

    private fun mobileMetadata(): UserAgentMetadata {
        val major = Regex("Chrome/(\\d+)").find(mobileUa)?.groupValues?.get(1) ?: "124"
        val full = major + ".0.0.0"
        val brands = listOf(
            UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(full).build(),
            UserAgentMetadata.BrandVersion.Builder().setBrand("Not-A.Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build(),
            UserAgentMetadata.BrandVersion.Builder().setBrand("beearo").setMajorVersion("1").setFullVersion("1.0").build()
        )
        return UserAgentMetadata.Builder()
            .setBrandVersionList(brands)
            .setFullVersion(full)
            .setPlatform("Android")
            .setPlatformVersion(Build.VERSION.RELEASE)
            .setModel(Build.MODEL)
            .setMobile(true)
            .build()
    }

    private fun desktopMetadata(): UserAgentMetadata {
        val major = Regex("Chrome/(\\d+)").find(mobileUa)?.groupValues?.get(1) ?: "124"
        val full = major + ".0.0.0"
        val brands = listOf(
            UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(full).build(),
            UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(major).setFullVersion(full).build(),
            UserAgentMetadata.BrandVersion.Builder().setBrand("Not-A.Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build()
        )
        return UserAgentMetadata.Builder()
            .setBrandVersionList(brands)
            .setFullVersion(full)
            .setPlatform("Linux")
            .setPlatformVersion("6.5.0")
            .setArchitecture("x86")
            .setModel("")
            .setMobile(false)
            .setBitness(64)
            .build()
    }

    private fun applyClientIdentity(s: WebSettings, desktop: Boolean, touchMetadata: Boolean) {
        s.userAgentString = if (desktop) desktopUa else mobileUa
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                WebSettingsCompat.setUserAgentMetadata(s, if (desktop) desktopMetadata() else mobileMetadata())
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
            }
        } catch (e: Exception) {
        }
    }

    private val tldChoices = listOf(".com", ".in", ".org", ".net", ".co.in", ".io", ".ai", ".app", ".edu", ".gov")

    private fun defaultTld(): String {
        val t = (prefs.getString("tld", ".com") ?: ".com").trim().lowercase()
        return if (t.startsWith(".")) t else "." + t
    }

    private fun chooseTld() {
        val names = tldChoices + "Other..."
        val idx = tldChoices.indexOf(defaultTld()).let { if (it < 0) tldChoices.size else it }
        showChoiceSheet("Default domain ending", names, idx) { i ->
            if (i < tldChoices.size) {
                prefs.edit().putString("tld", tldChoices[i]).apply()
                toast("Default domain: " + tldChoices[i])
            } else {
                askCustomTld()
            }
        }
    }

    private fun askCustomTld() {
        val input = EditText(this)
        input.setSingleLine()
        input.hint = ".co.uk"
        dlg()
            .setTitle("Domain ending")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val v = input.text.toString().trim().lowercase()
                if (v.length >= 2) {
                    prefs.edit().putString("tld", if (v.startsWith(".")) v else "." + v).apply()
                    toast("Default domain: " + defaultTld())
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- recent searches (never recorded in private tabs) ----

    // Searches made in private tabs are kept in memory only: they are offered again while private tabs are open and
    // are forgotten when the last private tab closes. They are never written to disk.
    private val privateRecents = ArrayList<String>()

    /** Earlier searches that contain (or equal) what the person is typing now, newest first. */
    private fun matchingRecents(typed: String, priv: Boolean, limit: Int = 3): List<String> {
        val q = typed.trim()
        if (q.isEmpty()) return emptyList()
        val source = if (priv) synchronized(privateRecents) { ArrayList(privateRecents) } else recentSearches()
        return source.filter { it.contains(q, true) }.take(limit)
    }

    private fun recentSearches(): List<String> = try {
        val a = JSONArray(prefs.getString("recent_searches", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun recordSearch(q: String, priv: Boolean = false) {
        val t = q.trim().take(80)
        if (t.isEmpty()) return
        if (priv) {
            synchronized(privateRecents) {
                privateRecents.removeAll { it.equals(t, true) }
                privateRecents.add(0, t)
                while (privateRecents.size > 20) privateRecents.removeAt(privateRecents.size - 1)
            }
            return
        }
        val l = recentSearches().toMutableList()
        l.removeAll { it.equals(t, true) }
        l.add(0, t)
        prefs.edit().putString("recent_searches", JSONArray(l.take(20)).toString()).apply()
    }

    /** A search typed on the start page (kind: web, img or vid) or tapped from Recent searches. */
    private fun runSearch(tab: Tab, kind: String, q: String) {
        val text = q.trim()
        if (text.isEmpty()) return
        // A complete address (.com, .in, any domain) always opens that website, whatever search type is selected.
        val direct = directDomainUrl(text)
        if (direct != null) {
            navigate(tab, direct)
            return
        }
        val b = typedSearchBases()
        val base = when (kind) {
            "img" -> b.second
            "vid" -> b.third
            else -> b.first
        }
        recordSearch(text, tab.priv)
        navigate(tab, base + Uri.encode(text))
    }

    private fun searchBaseName(): String = allEngines().first { it.second == searchBase() }.first

    private fun typedSearchBases(): Triple<String, String, String> {
        val web = searchBase()
        return when {
            web.startsWith("https://duckduckgo.com") -> Triple(web, "https://duckduckgo.com/?iax=images&ia=images&q=", "https://duckduckgo.com/?iax=videos&ia=videos&q=")
            web.startsWith("https://www.bing.com") -> Triple(web, "https://www.bing.com/images/search?q=", "https://www.bing.com/videos/search?q=")
            else -> Triple(web, "https://www.google.com/search?tbm=isch&q=", "https://www.google.com/search?tbm=vid&q=")
        }
    }

    private fun searchScript(): String {
        val b = typedSearchBases()
        return "<script>var B={web:" + JSONObject.quote(b.first) + ",img:" + JSONObject.quote(b.second) + ",vid:" + JSONObject.quote(b.third) +
            "};var cur='web';function pick(k){var v=document.getElementById('q').value.trim();if(v){cur=k;go();return;}cur=k;['web','img','vid'].forEach(function(x){document.getElementById('c-'+x).className=(x===k)?'chip on':'chip';});" +
            "document.getElementById('q').placeholder=(k==='web')?'Search the web or type an address':(k==='img'?'Search images':'Search videos');}" +
            "function isDomain(v){return /^(https?:\\/\\/\\S+|(localhost|[a-z0-9-]+(\\.[a-z0-9-]+)+)(:\\d+)?([\\/?#]\\S*)?)$/i.test(v)&&!/\\.\\./.test(v)&&!/\\s/.test(v);}" +
            "function goWithQuery(v){if(!v){return false;}if(isDomain(v)){var loc=/^(localhost|\\d{1,3}(\\.\\d{1,3}){3})([:\\/?#]|$)/i.test(v);location.href=/^https?:\\/\\//i.test(v)?v:(loc?'http://':'https://')+v;return false;}location.href='rweb://s?k='+cur+'&q='+encodeURIComponent(v);return false;}" +
            "function go(){return goWithQuery(document.getElementById('q').value.trim());}" +
            "window._renderSugg=function(list,recents){var box=document.getElementById('sugg');if(!box)return;list=Array.isArray(list)?list:[];recents=Array.isArray(recents)?recents:[];var seen={},all=[];recents.forEach(function(r){seen[String(r).toLowerCase()]=1;all.push([r,true]);});list.forEach(function(x){var k=String(x).toLowerCase();if(!seen[k]){seen[k]=1;all.push([x,false]);}});if(!all.length){box.style.display='none';box.innerHTML='';return;}box.innerHTML='';all.forEach(function(it){var btn=document.createElement('button');btn.type='button';btn.className='sugg-item';btn.textContent=(it[1]?'\u21BA  ':'')+it[0];btn.onclick=function(){document.getElementById('q').value=it[0];goWithQuery(it[0]);};box.appendChild(btn);});box.style.display='block';};" +
            "window.addEventListener('DOMContentLoaded',function(){var inp=document.getElementById('q');if(inp){var t=null;inp.addEventListener('input',function(){clearTimeout(t);var val=inp.value;t=setTimeout(function(){if(window.BeearoBridge&&BeearoBridge.requestSuggestions){BeearoBridge.requestSuggestions(val);} },160);});}setTimeout(function(){_secReady=true;},80);});" +
            "var _secReady=false;" +
            "function saveSec(d){if(!_secReady)return;var k=d.getAttribute('data-sec');if(k){location.href='rweb://toggle?k='+encodeURIComponent(k)+'&v='+(d.open?'1':'0');}}function filterCategory(s,c,b){if(typeof c==='undefined'){return;}var r=document.getElementById(s==='vids'?'vids':'news');if(!r){return;}" +
            "r.querySelectorAll(s==='vids'?'.vc':'.nw').forEach(function(e){var late=e.getAttribute('data-late')==='1';" +
            "var show=(c==='All')?!late:((e.getAttribute('data-cat')||'').split(' ').indexOf(c)>=0);e.style.display=show?'':'none';});" +
            "r.querySelectorAll('.cchip').forEach(function(x){x.classList.remove('on');});if(b){b.classList.add('on');}}</script>"
    }

    private fun hideSuggestions() {
        suggestDebounceRunnable?.let { handler.removeCallbacks(it) }
        if (::suggestBox.isInitialized) suggestBox.visibility = View.GONE
    }

    private fun openAddress(target: String) {
        hideKeyboard()
        hideSuggestions()
        val t = currentOrNull() ?: return
        navigate(t, if (isHttp(target)) target else "https://" + target)
    }

    private fun searchFor(q: String) {
        hideKeyboard()
        hideSuggestions()
        currentOrNull()?.let {
            recordSearch(q, it.priv)
            navigate(it, searchBase() + Uri.encode(q))
        }
    }

    private fun launchVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Say what to search")
        try {
            voicePicker.launch(i)
        } catch (e: Exception) {
            toast("Voice search isn't available on this phone")
        }
    }

    private fun openPhotoSearch() {
        hideSuggestions()
        val t = currentOrNull() ?: return
        // Google Lens only offers its upload page to desktop browsers; navigate() switches this tab to the desktop
        // identity for it (and back afterwards). Loading it directly with loadUrl() left it on the mobile identity.
        val url = if (searchBase().startsWith("https://www.bing.com")) "https://www.bing.com/visualsearch" else "https://lens.google.com/"
        navigate(t, url)
        toast("Choose or take a photo on the page")
    }

    private fun suggestTextColor(): Int = if (isDark()) INK else Color.parseColor("#0F172A")

    /** Same look as the start page's suggestion box: a rounded card with a sky-blue border and thin dividers. */
    private fun styleSuggestBox() {
        val dark = isDark()
        val bg = GradientDrawable()
        bg.setColor(if (dark) BAR else Color.WHITE)
        bg.cornerRadius = dp(18).toFloat()
        bg.setStroke(dp(1), SKY)
        suggestBox.background = bg
        suggestBox.clipToOutline = true
        suggestBox.elevation = dp(12).toFloat()
        suggestBox.setPadding(0, 0, 0, 0)
        suggestBox.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        suggestBox.dividerDrawable = suggestDivider()
    }

    private fun suggestDivider(): Drawable {
        val d = GradientDrawable()
        d.setColor(if (isDark()) HAIRLINE else Color.parseColor("#E2E8F0"))
        d.setSize(0, dp(1))
        return d
    }

    private fun updateSuggestVisibility() {
        if (!::suggestBox.isInitialized) return
        var any = false
        for (i in 0 until suggestBox.childCount) {
            if (suggestBox.getChildAt(i).visibility == View.VISIBLE) any = true
        }
        suggestBox.visibility = if (any) View.VISIBLE else View.GONE
    }

    private fun suggestRow(title: String, @Suppress("UNUSED_PARAMETER") sub: String?, onClick: () -> Unit): View {
        val t = TextView(this)
        t.text = title
        t.textSize = 14f
        t.setTextColor(suggestTextColor())
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        t.setPadding(dp(16), dp(12), dp(16), dp(12))
        t.background = ripple()
        t.setOnClickListener { onClick() }
        return t
    }

    private fun searchTypeRow(q: String): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(4), dp(6), dp(4), dp(2))
        val bases = typedSearchBases()
        fun chip(label: String, action: () -> Unit) {
            val c = TextView(this)
            c.text = label
            c.textSize = 13f
            c.setTextColor(INK)
            c.gravity = Gravity.CENTER
            c.background = surfaceDrawable(BAR, 999f)
            c.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(0, dp(34), 1f)
            lp.rightMargin = dp(6)
            row.addView(c, lp)
        }
        chip("Images") {
            hideKeyboard()
            hideSuggestions()
            currentOrNull()?.web?.loadUrl(bases.second + Uri.encode(q))
        }
        chip("Videos") {
            hideKeyboard()
            hideSuggestions()
            currentOrNull()?.web?.loadUrl(bases.third + Uri.encode(q))
        }
        chip("Voice") {
            hideKeyboard()
            hideSuggestions()
            launchVoice()
        }
        chip("Photo") {
            hideKeyboard()
            openPhotoSearch()
        }
        return row
    }

    private fun autocompleteUrl(query: String): String {
        val encoded = Uri.encode(query)
        val base = searchBase()
        return when {
            base.startsWith("https://duckduckgo.com") ->
                "https://duckduckgo.com/ac/?q=$encoded&type=list"
            base.startsWith("https://www.bing.com") ->
                "https://api.bing.com/osjson.aspx?query=$encoded"
            else ->
                "https://suggestqueries.google.com/complete/search?client=firefox&q=$encoded"
        }
    }

    private fun parseSuggestions(rawJson: String): List<String> {
        return try {
            val arr = JSONArray(rawJson)
            val list = arr.optJSONArray(1) ?: return emptyList()
            val out = ArrayList<String>(list.length())
            for (i in 0 until list.length()) {
                val s = list.optString(i, "").trim()
                if (s.isNotEmpty() && s !in out) {
                    out.add(s)
                    if (out.size >= 6) break
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Private tabs get live suggestions too. The request carries no cookies and nothing is stored from it.
    private fun fetchLiveSuggestions(query: String, gen: Int) {
        runIo {
            val items = try {
                val url = URL(autocompleteUrl(query))
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1500
                    readTimeout = 1500
                    setRequestProperty("User-Agent", mobileUa)
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        parseSuggestions(body)
                    } else {
                        emptyList()
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                emptyList()
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (gen != suggestGeneration.get()) return@runOnUiThread
                val currentText = address.text?.toString()?.trim() ?: ""
                if (currentText != query || !address.hasFocus() || isHttp(currentText)) return@runOnUiThread
                renderLiveSuggestions(items)
            }
        }
    }

    /** A complete domain opens that website; anything else is searched. */
    private fun openSearchOrAddress(text: String) {
        val direct = directDomainUrl(text)
        if (direct != null) {
            openAddress(direct)
        } else {
            address.setText(text)
            searchFor(text)
        }
    }

    private fun renderLiveSuggestions(items: List<String>) {
        val box = liveSuggestContainer ?: return
        box.removeAllViews()
        for (suggestion in items.filter { it.lowercase() !in shownRecents }) {
            box.addView(
                suggestRow(suggestion, searchBaseName()) {
                    openSearchOrAddress(suggestion)
                }
            )
        }
        box.visibility = if (box.childCount == 0) View.GONE else View.VISIBLE
        updateSuggestVisibility()
    }

    private fun refreshSuggestions(text: String) {
        if (!::suggestBox.isInitialized) return
        val gen = suggestGeneration.incrementAndGet()
        val q = text.trim()
        if (q.isEmpty() || isHttp(q)) {
            hideSuggestions()
            return
        }
        suggestBox.removeAllViews()
        liveSuggestContainer = null
        styleSuggestBox()

        // Only a complete address (it has a domain ending) gets a "Go to" row. Plain words are never turned into
        // guessed .com / .in / .org names; they get earlier searches and live search suggestions instead.
        val directTarget = directDomainUrl(q)
        if (directTarget != null) {
            suggestBox.addView(suggestRow("Go to " + q, null) { openAddress(directTarget) })
        }
        val isPrivate = currentOrNull()?.priv == true

        val recents = matchingRecents(q, isPrivate)
        shownRecents = recents.map { it.lowercase() }.toSet()
        for (r in recents) {
            suggestBox.addView(suggestRow("\u21BA  " + r, null) { openSearchOrAddress(r) })
        }

        val liveBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = suggestDivider()
        }
        liveSuggestContainer = liveBox
        suggestBox.addView(liveBox)

        if (!isPrivate) {
            val hits = loadList("history").filter { it.first.contains(q, true) || it.second.contains(q, true) }.take(3)
            for (h in hits) {
                suggestBox.addView(suggestRow(if (h.first.isBlank()) h.second else h.first, h.second) { openAddress(h.second) })
            }
        }
        updateSuggestVisibility()

        if (q.length >= 2) {
            fetchLiveSuggestions(q, gen)
        }
    }

    private fun openVrViewer() {
        newTab(null)
        val t = currentOrNull() ?: return
        t.title = "360 viewer"
        t.web.loadDataWithBaseURL("https://rweb.local/", VrViewer.HTML, "text/html", "utf-8", null)
    }

    /**
     * The address bar is hidden on the start page, where the big search box (with its own suggestions) is the one
     * search field. It appears as soon as a website, history or other page is open, and is hidden in full-screen app mode.
     */
    private fun updateTopBar() {
        val t = currentOrNull()
        val onStart = t != null && t.url.isEmpty()
        val showTop = !barsHidden && !onStart
        topBar.visibility = if (showTop) View.VISIBLE else View.GONE
        if (!showTop) hideSuggestions()
        if (::statusSpacer.isInitialized && ::navSpacer.isInitialized) {
            statusSpacer.setBackgroundColor(
                when {
                    onStart && (t?.priv == true || isDark()) -> BG
                    onStart -> Color.parseColor("#F8FAFC")
                    t?.priv == true -> PRIV
                    else -> BAR
                }
            )
            navSpacer.setBackgroundColor(BG)
        }
    }

    private fun setBarsHidden(hidden: Boolean) {
        barsHidden = hidden
        updateTopBar()
        islandWrap.visibility = if (hidden) View.GONE else View.VISIBLE
        floatMenu.visibility = if (hidden) View.VISIBLE else View.GONE
    }

    private fun letterIcon(letter: String): Icon {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = BAR
        c.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6f
        paint.color = SKY
        c.drawCircle(size / 2f, size / 2f, size / 2f - 3f, paint)
        paint.style = Paint.Style.FILL
        paint.color = INK
        paint.textSize = 96f
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        c.drawText(letter, size / 2f, size / 2f + 33f, paint)
        return Icon.createWithBitmap(bmp)
    }

    private fun addToHomeScreen() {
        val t = currentOrNull() ?: return
        val host = hostOf(t.url)
        if (t.priv || host == null) {
            toast("Open a website in a normal tab first")
            return
        }
        val sm = getSystemService(ShortcutManager::class.java)
        if (sm == null || !sm.isRequestPinShortcutSupported) {
            toast("Your launcher doesn't support home screen shortcuts")
            return
        }
        val label = (if (t.title.isBlank()) host else t.title).take(24)
        val launch = Intent(this, MainActivity::class.java)
        launch.action = Intent.ACTION_VIEW
        launch.data = Uri.parse(t.url)
        launch.putExtra("app_mode", true)
        // A new id every time: if a shortcut with the same id was pinned before, Android only updates it quietly
        // and never shows the "Add to home screen" prompt, which looked like nothing happened.
        val info = ShortcutInfo.Builder(this, "site-" + host + "-" + System.currentTimeMillis())
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(letterIcon(host.removePrefix("www.").take(1).uppercase()))
            .setIntent(launch)
            .build()
        val asked = try {
            sm.requestPinShortcut(info, null)
        } catch (e: Exception) {
            false
        }
        if (asked) {
            dlg()
                .setTitle("Add to home screen")
                .setMessage("Confirm the prompt from your launcher to add " + label + ".\n\nIf no prompt appeared, open Settings → Apps → beearo → Permissions and allow \"Home screen shortcuts\" (some phones keep it off by default), then try again.")
                .setPositiveButton("OK", null)
                .show()
        } else {
            toast("Your launcher refused the shortcut. Allow home screen shortcuts for beearo in Settings.")
        }
    }

    private fun loadAdBlockSettings() {
        adBlockOn = prefs.getBoolean("adblock", true)
        pausedHosts = prefs.getStringSet("adblock_paused", emptySet())?.toSet() ?: emptySet()
    }

    private fun hostOf(url: String): String? = if (isHttp(url)) Uri.parse(url).host?.lowercase() else null

    private fun reloadCurrent() {
        val t = currentOrNull() ?: return
        if (t.url.isEmpty()) loadStart(t.web) else t.web.reload()
    }

    private fun toggleAdBlock() {
        adBlockOn = !adBlockOn
        prefs.edit().putBoolean("adblock", adBlockOn).apply()
        reloadCurrent()
        toast(if (adBlockOn) "Ad and tracker blocking on" else "Ad and tracker blocking off")
    }

    private fun togglePauseHere() {
        val host = currentOrNull()?.let { hostOf(it.url) }
        if (host == null) {
            toast("Open a website first")
            return
        }
        val set = pausedHosts.toMutableSet()
        val paused = if (set.contains(host)) {
            set.remove(host)
            false
        } else {
            set.add(host)
            true
        }
        prefs.edit().putStringSet("adblock_paused", set).apply()
        pausedHosts = set
        reloadCurrent()
        toast(if (paused) "Blocking paused on " + host else "Blocking active on " + host)
    }

    private fun showCustomFeedManager(isVideos: Boolean) {
        val key = if (isVideos) "custom_video_feeds" else "custom_news_feeds"
        val title = if (isVideos) "Custom video channels" else "Custom news feeds"
        val (d, box, list) = listSheet(title, 4)

        fun render() {
            val feeds = getCustomFeeds(key)
            list.removeAllViews()
            if (feeds.isEmpty()) {
                list.addView(emptyNote("No custom feeds yet"))
                return
            }
            for ((i, f) in feeds.withIndex()) {
                val x = icon("close", INK)
                x.setPadding(dp(12), dp(12), dp(12), dp(12))
                x.contentDescription = "Remove feed"
                x.background = ripple()
                x.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                x.setOnClickListener {
                    dlg()
                        .setTitle("Delete feed?")
                        .setMessage(f.first)
                        .setPositiveButton("Delete") { _, _ ->
                            val latest = getCustomFeeds(key)
                            if (i < latest.size) latest.removeAt(i)
                            saveCustomFeeds(key, latest)
                            render()
                            toast("Feed removed")
                            if (isVideos) refreshVideos() else refreshNews()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                list.addView(cardRow(f.first, f.second, x, false, null), rowLp())
            }
        }
        render()

        val addLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        addLp.topMargin = dp(8)
        box.addView(pillButton(if (isVideos) "Add channel" else "Add feed", true) {
            d.dismiss()
            showAddFeedDialog(isVideos)
        }, addLp)
        d.show()
    }

    private fun showAddFeedDialog(isVideos: Boolean) {
        val key = if (isVideos) "custom_video_feeds" else "custom_news_feeds"
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dp(20), dp(10), dp(20), dp(10))

        val nameInput = EditText(this)
        nameInput.hint = "Feed or Channel Name"
        nameInput.setSingleLine()
        layout.addView(nameInput)

        val urlInput = EditText(this)
        urlInput.hint = "RSS or YouTube Feed URL"
        urlInput.setSingleLine()
        layout.addView(urlInput)

        dlg()
            .setTitle(if (isVideos) "Add Video Channel" else "Add News Feed")
            .setView(layout)
            .setPositiveButton("Add") { _, _ ->
                val name = nameInput.text.toString().trim()
                val url = urlInput.text.toString().trim()
                if (name.isEmpty() || url.isEmpty()) {
                    toast("Fields cannot be empty")
                } else if (!isHttp(url)) {
                    toast("The URL must start with http:// or https://")
                } else {
                    val feeds = getCustomFeeds(key).toMutableList()
                    feeds.add(Pair(name, url))
                    saveCustomFeeds(key, feeds)
                    toast("Feed added successfully")
                    if (isVideos) refreshVideos() else refreshNews()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- History page (rweb://history): its own page with search, per-entry delete and "Clear all history" ----

    private var historyQuery = ""

    private fun openHistoryPage() {
        val t = currentOrNull() ?: return
        historyQuery = ""
        t.web.loadDataWithBaseURL(
            HistoryPage.URL, HistoryPage.page(isDark(), loadList("history"), ""), "text/html", "utf-8", HistoryPage.URL
        )
    }

    /** Re-draws the list inside the open History page, without adding another entry to the back stack. */
    private fun refreshHistoryPage(tab: Tab) {
        val body = HistoryPage.body(loadList("history"), historyQuery)
        tab.web.evaluateJavascript("document.body.innerHTML=" + JSONObject.quote(body) + ";", null)
    }

    private fun handleHistoryLink(tab: Tab, u: Uri) {
        when (u.lastPathSegment) {
            "search" -> {
                historyQuery = u.getQueryParameter("q") ?: ""
                refreshHistoryPage(tab)
            }
            "delete" -> {
                val target = u.getQueryParameter("u") ?: return
                val l = loadList("history")
                l.removeAll { it.second == target }
                saveList("history", l)
                refreshHistoryPage(tab)
            }
            "clear" -> {
                dlg()
                    .setTitle("Clear all history?")
                    .setMessage("This removes every page from your browsing history. Bookmarks and downloads stay.")
                    .setPositiveButton("Clear history") { _, _ ->
                        saveList("history", emptyList())
                        historyQuery = ""
                        refreshHistoryPage(tab)
                        toast("History cleared")
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private val SHEET = Color.parseColor("#131622")
    private val HAIRLINE = Color.parseColor("#1F2433")
    private val SKY_GLOW = Color.parseColor("#6638BDF8")
    private val SKY_TINT = Color.parseColor("#2438BDF8")

    private fun dlg(): AlertDialog.Builder =
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun ripple(): Drawable = RippleDrawable(ColorStateList.valueOf(SKY_GLOW), null, null)

    // The shared IconDrawable only draws these. Every other icon used in the menus and sheets is drawn by MenuIcon,
    // which is why New tab, Bookmark, History, Downloads, Copy link and QR code had empty circles before.
    private val nativeIcons = setOf("back", "forward", "home", "menu", "reload", "shield", "share", "search", "lock")

    private fun makeIcon(kind: String, color: Int): Drawable =
        if (kind in nativeIcons) IconDrawable(kind, color) else MenuIcon(kind, color)

    private fun icon(kind: String, color: Int): ImageView {
        val iv = ImageView(this)
        iv.setImageDrawable(makeIcon(kind, color))
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        return iv
    }

    private fun cell(child: View, sizeDp: Int, desc: String, onClick: () -> Unit): FrameLayout {
        val c = FrameLayout(this)
        c.contentDescription = desc
        c.background = ripple()
        c.setOnClickListener { onClick() }
        c.addView(child, FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
        return c
    }

    private fun newSheet(heightPx: Int): Pair<Dialog, LinearLayout> {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(SHEET)
        bg.setStroke(dp(1), SKY_GLOW)
        val r = dp(24).toFloat()
        bg.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        box.background = bg
        box.setPadding(dp(16), dp(10), dp(16), dp(20))
        d.setContentView(box)
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(minOf(resources.displayMetrics.widthPixels, dp(560)), heightPx)
            w.setWindowAnimations(android.R.style.Animation_InputMethod)
            w.setGravity(Gravity.BOTTOM)
        }
        return Pair(d, box)
    }

    private fun sheetHandle(box: LinearLayout) {
        val h = View(this)
        h.background = surfaceDrawable(MUTE, 999f, strokeDp = 0)
        val lp = LinearLayout.LayoutParams(dp(40), dp(4))
        lp.gravity = Gravity.CENTER_HORIZONTAL
        lp.bottomMargin = dp(10)
        box.addView(h, lp)
    }

    private fun sheetTitle(box: LinearLayout, text: String, bottomDp: Int = 10): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 16f
        t.setTextColor(INK)
        t.setTypeface(t.typeface, Typeface.BOLD)
        t.setPadding(dp(4), dp(4), dp(4), dp(bottomDp))
        box.addView(t)
        return t
    }

    private fun stateChip(label: String, on: Boolean): TextView {
        val c = TextView(this)
        c.text = label
        c.textSize = 11f
        c.setTypeface(c.typeface, Typeface.BOLD)
        c.setTextColor(if (on) SKY else MUTE)
        c.background = surfaceDrawable(
            if (on) SKY_TINT else BAR,
            999f,
            if (on) SKY else HAIRLINE,
            1
        )
        c.setPadding(dp(12), dp(5), dp(12), dp(5))
        return c
    }

    private fun pillButton(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        val b = TextView(this)
        b.text = label
        b.textSize = 14f
        b.setTypeface(b.typeface, Typeface.BOLD)
        b.setTextColor(if (accent) Color.WHITE else INK)
        b.gravity = Gravity.CENTER
        b.background = surfaceDrawable(
            if (accent) ROYAL else BAR,
            999f,
            if (accent) SKY else HAIRLINE,
            1
        )
        b.setPadding(dp(16), dp(11), dp(16), dp(11))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun rowLp(bottomDp: Int = 8): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(bottomDp)
        return lp
    }

    private fun cardRow(
        title: String,
        sub: String?,
        trailing: View?,
        highlight: Boolean,
        onClick: (() -> Unit)?
    ): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val fill = if (highlight) SKY_TINT else BAR
        val stroke = if (highlight) SKY else HAIRLINE
        row.background = surfaceDrawable(fill, 18f, stroke, 1)
        row.setPadding(dp(14), dp(12), dp(if (trailing != null) 8 else 14), dp(12))
        if (onClick != null) row.setOnClickListener { onClick() }
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = title
        t.textSize = 14f
        t.setTextColor(INK)
        if (highlight) t.setTypeface(t.typeface, Typeface.BOLD)
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        col.addView(t)
        if (!sub.isNullOrBlank()) {
            val s = TextView(this)
            s.text = sub
            s.textSize = 12f
            s.setTextColor(MUTE)
            s.maxLines = 1
            s.ellipsize = TextUtils.TruncateAt.END
            col.addView(s)
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (trailing != null) {
            val lp = (trailing.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.leftMargin = dp(8)
            row.addView(trailing, lp)
        }
        return row
    }

    private fun listSheet(title: String, bottomDp: Int = 10): Triple<Dialog, LinearLayout, LinearLayout> {
        val screenH = resources.displayMetrics.heightPixels
        val (d, box) = newSheet((screenH * 0.72).toInt())
        sheetHandle(box)
        sheetTitle(box, title, bottomDp)
        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return Triple(d, box, list)
    }

    private fun emptyNote(text: String): TextView {
        val empty = TextView(this)
        empty.text = text
        empty.textSize = 14f
        empty.setTextColor(MUTE)
        empty.gravity = Gravity.CENTER
        empty.setPadding(0, dp(40), 0, dp(40))
        return empty
    }

    private fun showChoiceSheet(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        val (d, _, list) = listSheet(title)
        for ((i, label) in items.withIndex()) {
            val on = i == selected
            val check = if (on) icon("check", SKY).apply { layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)) } else null
            list.addView(cardRow(label, null, check, on) {
                d.dismiss()
                onPick(i)
            }, rowLp())
        }
        d.show()
    }

    private fun attachTabSwipeGestures(view: View) {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null || tabs.size < 2) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (Math.abs(dx) < dp(70) || Math.abs(dx) < Math.abs(dy) * 1.5f) return false
                if (Math.abs(vx) < 250f) return false
                if (dx < 0 && cur < tabs.size - 1) {
                    switchTo(cur + 1)
                    return true
                }
                if (dx > 0 && cur > 0) {
                    switchTo(cur - 1)
                    return true
                }
                return false
            }
        })
        view.setOnTouchListener { _, ev ->
            detector.onTouchEvent(ev)
            false
        }
    }

    private fun showTabs() {
        val screenH = resources.displayMetrics.heightPixels
        val (d, box) = newSheet((screenH * 0.72).toInt())
        sheetHandle(box)

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(4), dp(4), dp(4), dp(12))
        val title = TextView(this)
        title.text = "Tabs (" + tabs.size + ")"
        title.textSize = 16f
        title.setTextColor(INK)
        title.setTypeface(title.typeface, Typeface.BOLD)
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val privBtn = pillButton("Private", false) {
            d.dismiss()
            newTab(null, true)
        }
        val newBtn = pillButton("+ New", true) {
            d.dismiss()
            newTab(null)
        }
        val bLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bLp.leftMargin = dp(8)
        head.addView(privBtn)
        head.addView(newBtn, bLp)
        box.addView(head)

        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun render() {
            list.removeAllViews()
            title.text = "Tabs (" + tabs.size + ")"
            for ((i, t) in tabs.withIndex()) {
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                list.addView(tabRow(t, i == cur, {
                    d.dismiss()
                    switchTo(i)
                }) {
                    closeTab(i)
                    if (tabs.size <= 1) d.dismiss() else render()
                }, lp)
            }
        }
        render()
        d.show()
    }

    private fun tabRow(t: Tab, selected: Boolean, onSelect: () -> Unit, onClose: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val fill = when {
            t.priv -> PRIV
            selected -> SKY_TINT
            else -> BAR
        }
        val stroke = when {
            selected -> SKY
            t.priv -> SKY_GLOW
            else -> HAIRLINE
        }
        row.background = surfaceDrawable(fill, 18f, stroke, if (selected) 2 else 1)
        row.setPadding(dp(12), dp(10), dp(4), dp(10))
        row.setOnClickListener { onSelect() }

        val badge = TextView(this)
        badge.gravity = Gravity.CENTER
        badge.textSize = 14f
        badge.setTypeface(badge.typeface, Typeface.BOLD)
        badge.setTextColor(if (t.priv || selected) SKY else INK)
        badge.background = surfaceDrawable(BG, 999f, if (selected) SKY else HAIRLINE, 1)
        badge.text = if (t.priv) "\uD83D\uDD76" else (t.title.trim().take(1).uppercase().ifEmpty { "b" })
        row.addView(badge, LinearLayout.LayoutParams(dp(40), dp(40)))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, dp(8), 0)
        val name = TextView(this)
        name.text = (if (t.priv) "Private · " else "") + t.title
        name.textSize = 14f
        name.setTextColor(INK)
        if (selected) name.setTypeface(name.typeface, Typeface.BOLD)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        val sub = TextView(this)
        sub.text = if (t.url.isEmpty()) "Start page" else t.url
        sub.textSize = 12f
        sub.setTextColor(MUTE)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        col.addView(name)
        col.addView(sub)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val x = icon("close", INK)
        x.setPadding(dp(12), dp(12), dp(12), dp(12))
        x.contentDescription = "Close tab"
        x.background = ripple()
        x.setOnClickListener { onClose() }
        row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
        return row
    }

    private fun showMenu() {
        val t = currentOrNull() ?: return
        val host = hostOf(t.url)
        val screenH = resources.displayMetrics.heightPixels
        val (d, box) = newSheet((screenH * 0.78).toInt())
        sheetHandle(box)

        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.HORIZONTAL
        grid.setPadding(0, dp(4), 0, dp(14))
        grid.addView(quickTile(d, "new_tab", "New tab") { newTab(null) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        grid.addView(quickTile(d, "shield", "Private") { newTab(null, true) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        grid.addView(quickTile(d, "bookmark", "Bookmark") { addBookmark() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        grid.addView(quickTile(d, "share", "Share") { sharePage() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(grid)

        val scroll = ScrollView(this)
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun addSection(text: String) {
            val h = TextView(this)
            h.text = text.uppercase()
            h.textSize = 11f
            h.letterSpacing = 0.08f
            h.setTextColor(SKY)
            h.setTypeface(h.typeface, Typeface.BOLD)
            h.setPadding(dp(8), dp(14), dp(8), dp(6))
            list.addView(h)
        }

        fun addAction(kind: String, title: String, subtitle: String? = null, pill: String? = null, pillOn: Boolean = false, action: () -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = surfaceDrawable(BAR, 16f)
            row.setPadding(dp(12), dp(10), dp(12), dp(10))
            row.setOnClickListener {
                d.dismiss()
                action()
            }
            val ic = icon(kind, INK)
            val icLp = LinearLayout.LayoutParams(dp(22), dp(22))
            icLp.rightMargin = dp(14)
            row.addView(ic, icLp)
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            val t1 = TextView(this)
            t1.text = title
            t1.textSize = 14f
            t1.setTextColor(INK)
            col.addView(t1)
            if (subtitle != null) {
                val t2 = TextView(this)
                t2.text = subtitle
                t2.textSize = 12f
                t2.setTextColor(MUTE)
                t2.maxLines = 1
                t2.ellipsize = TextUtils.TruncateAt.END
                col.addView(t2)
            }
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (pill != null) {
                val p = stateChip(pill, pillOn)
                val pLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                pLp.leftMargin = dp(8)
                row.addView(p, pLp)
            }
            list.addView(row, rowLp(6))
        }

        addSection("Library")
        addAction("bookmark", "Bookmarks") { showBookmarks() }
        addAction("history", "History") { openHistoryPage() }
        addAction("download", "Downloads") { showDownloads() }
        addAction("link", "Copy link") { copyLink() }
        addAction("qr", "Scan QR code") { scanQr() }
        addAction("qr", "Show QR code", "Share this page as a code") { showPageQr() }
        addAction("home", "Add to home screen", "Opens like an app") { addToHomeScreen() }

        addSection("Page")
        addAction("search", "Find in page") { findInPage() }
        addAction("reader", if (t.readerUrl != null) "Exit reading mode" else "Reading mode") { toggleReader() }
        addAction("desktop", "Desktop site", null, if (t.desktop) "ON" else "OFF", t.desktop) { toggleDesktop() }
        addAction("vr", "360° viewer", "Open a 360 photo or video") { openVrViewer() }
        addAction("fullscreen", if (barsHidden) "Show toolbars" else "Full screen", null, if (barsHidden) "ON" else "OFF", barsHidden) { setBarsHidden(!barsHidden) }
        addAction("text_size", "Text size", getTextZoom().toString() + "%") { chooseTextZoom() }
        if (host != null) {
            addAction("lock", "Site settings & permissions", host) { showSiteSettingsDialog() }
        }

        addSection("Privacy & Shields")
        val blockedCount = t.blocked.get()
        addAction("shield", "Ad & tracker blocking", if (blockedCount > 0) blockedCount.toString() + " blocked on this page" else null, if (adBlockOn) "ON" else "OFF", adBlockOn) { toggleAdBlock() }
        if (host != null) {
            val paused = pausedHosts.contains(host)
            addAction("pause", if (paused) "Resume blocking on this site" else "Pause blocking on this site", host) { togglePauseHere() }
        }
        addAction("cookie", "Third-party cookies", null, if (thirdPartyCookies()) "ALLOWED" else "BLOCKED", thirdPartyCookies()) { toggleThirdPartyCookies() }
        addAction("trash", "Clear browsing data") { clearData() }

        addSection("Settings")
        addAction("search", "Search engine", searchBaseName()) { chooseEngine() }
        addAction("globe", "Default domain ending", defaultTld()) { chooseTld() }
        addAction("palette", "Homepage theme", homeThemeMode().replaceFirstChar { it.uppercase() }) { toggleHomeTheme() }
        addAction("image", "Site icons on start page", null, if (siteIcons()) "ON" else "OFF", siteIcons()) { toggleIcons() }
        addAction("news", "Manage news feeds", "Add or remove RSS sources") { showCustomFeedManager(false) }
        addAction("video", "Manage video channels", "Add or remove YouTube channels") { showCustomFeedManager(true) }
        addAction("cloud", "Google Drive backup", "Back up or restore your data") { showDriveBackupSheet() }
        addAction("help", "Help & feedback") { showHelp() }
        d.show()
    }

    private fun quickTile(sheet: Dialog, kind: String, label: String, action: () -> Unit): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(4), dp(4), dp(4), dp(4))
        col.setOnClickListener {
            sheet.dismiss()
            action()
        }
        val circle = FrameLayout(this)
        circle.background = surfaceDrawable(BAR, 999f, SKY_GLOW, 1)
        circle.addView(icon(kind, SKY), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        col.addView(circle, LinearLayout.LayoutParams(dp(50), dp(50)))
        val t = TextView(this)
        t.text = label
        t.textSize = 12f
        t.setTextColor(INK)
        t.gravity = Gravity.CENTER
        val tLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tLp.topMargin = dp(6)
        col.addView(t, tLp)
        return col
    }

    private fun showHelp() {
        val (d, _, list) = listSheet("Help & feedback")
        val crashFile = File(filesDir, "crash_history.log")
        val hasLog = crashFile.exists() && crashFile.length() > 0L

        fun item(kind: String, title: String, sub: String, onClick: () -> Unit) {
            val ic = icon(kind, SKY).apply { layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)) }
            list.addView(cardRow(title, sub, ic, false) {
                d.dismiss()
                onClick()
            }, rowLp())
        }

        item("help", "How beearo works", "Quick tips for tabs, private mode, reading mode and blocking") { showTips() }
        item("share", "Send feedback", "Share a bug report or suggestion with the developer") { sendFeedback(null) }
        if (hasLog) {
            item("warning", "Share last crash report", "Saved on this device from an earlier unexpected close") {
                val log = try { crashFile.readText() } catch (e: Exception) { "" }
                sendFeedback(log)
            }
        }
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (e: Exception) { "1.0" }
        val foot = TextView(this)
        foot.text = "beearo " + ver + " · Android " + Build.VERSION.RELEASE
        foot.textSize = 12f
        foot.setTextColor(MUTE)
        foot.gravity = Gravity.CENTER
        foot.setPadding(0, dp(16), 0, dp(4))
        list.addView(foot)
        d.show()
    }

    private fun showTips() {
        val tips = listOf(
            "Tabs" to "Tap the tab counter in the bottom bar to switch tabs, open a new tab, or open a Private tab.",
            "Private tabs" to "History, cookies and site data are wiped automatically as soon as the last private tab is closed.",
            "Reading mode" to "Open any article and choose Reading mode in the menu for clean, distraction-free text.",
            "Ad & tracker blocking" to "On by default. If a website needs ads to work, pause blocking just for that site in the menu.",
            "Home screen apps" to "Choose Add to home screen in the menu to pin any website as a full-screen app icon.",
            "Google Drive backup" to "Save your bookmarks, feeds and settings to your own Google Drive and restore them on any phone."
        )
        val (d, _, list) = listSheet("How beearo works")
        for ((head, body) in tips) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = surfaceDrawable(BAR, 16f)
            card.setPadding(dp(14), dp(12), dp(14), dp(12))
            val t = TextView(this)
            t.text = head
            t.textSize = 14f
            t.setTextColor(INK)
            t.setTypeface(t.typeface, Typeface.BOLD)
            val b = TextView(this)
            b.text = body
            b.textSize = 13f
            b.setTextColor(MUTE)
            b.setPadding(0, dp(4), 0, 0)
            card.addView(t)
            card.addView(b)
            list.addView(card, rowLp())
        }
        d.show()
    }

    private fun sendFeedback(crashLog: String?) {
        val input = EditText(this)
        input.hint = if (crashLog != null) "What were you doing when it closed? (optional)" else "Describe what happened or what you'd like to see"
        input.minLines = 3
        input.maxLines = 6
        input.gravity = Gravity.TOP or Gravity.START
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(input)
        dlg()
            .setTitle(if (crashLog != null) "Share crash report" else "Send feedback")
            .setView(box)
            .setPositiveButton("Share") { _, _ ->
                val note = input.text.toString().trim()
                val ver = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (e: Exception) { "1.0" }
                val sb = StringBuilder("beearo ").append(ver).append(" · ")
                    .append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                    .append(" · Android ").append(Build.VERSION.RELEASE)
                if (note.isNotEmpty()) sb.append("\n\n").append(note)
                if (!crashLog.isNullOrBlank()) sb.append("\n\n").append(crashLog.take(12000))
                shareText(sb.toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addBookmark() {
        val t = currentOrNull() ?: return
        if (t.priv) {
            toast("Bookmarks can't be saved from private tabs")
            return
        }
        if (t.url.isEmpty() || t.url.startsWith("about:")) {
            toast("Open a page first")
            return
        }
        val list = loadList("bookmarks")
        list.removeAll { it.second == t.url }
        list.add(0, Pair(t.title, t.url))
        saveList("bookmarks", list)
        toast("Bookmarked")
    }

    private fun sharePage() {
        val t = currentOrNull() ?: return
        if (t.url.isEmpty() || t.url.startsWith("about:")) {
            toast("Open a page first")
            return
        }
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, t.title)
        send.putExtra(Intent.EXTRA_TEXT, t.url)
        try {
            startActivity(Intent.createChooser(send, "Share link"))
        } catch (e: Exception) {
            toast("No app can share links")
        }
    }

    private fun scanQr() {
        try {
            val scan = Intent("com.google.zxing.client.android.SCAN")
            scan.putExtra("SCAN_MODE", "QR_CODE_MODE")
            qrPicker.launch(scan)
        } catch (e: Exception) {
            toast("Install a QR scanner app to scan codes")
        }
    }

    private fun showPageQr() {
        val t = currentOrNull() ?: return
        if (!isHttp(t.url)) {
            toast("Open a web page first")
            return
        }
        val bmp = QrCode.render(t.url, dp(240))
        if (bmp == null) {
            toast("This link is too long for a QR code")
            return
        }
        val (d, box) = newSheet(ViewGroup.LayoutParams.WRAP_CONTENT)
        sheetHandle(box)
        sheetTitle(box, "Scan to open page", 4)
        val sub = TextView(this)
        sub.text = t.url
        sub.textSize = 12f
        sub.setTextColor(MUTE)
        sub.maxLines = 2
        sub.ellipsize = TextUtils.TruncateAt.MIDDLE
        sub.setPadding(dp(4), 0, dp(4), dp(14))
        box.addView(sub)

        val card = FrameLayout(this)
        card.background = surfaceDrawable(Color.WHITE, 20f, SKY_GLOW, 2)
        card.setPadding(dp(16), dp(16), dp(16), dp(16))
        val iv = ImageView(this)
        iv.setImageBitmap(bmp)
        card.addView(iv, FrameLayout.LayoutParams(dp(230), dp(230), Gravity.CENTER))
        val cLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        cLp.gravity = Gravity.CENTER_HORIZONTAL
        cLp.bottomMargin = dp(14)
        box.addView(card, cLp)

        box.addView(pillButton("Share link", true) {
            d.dismiss()
            sharePage()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        d.show()
    }

    private fun toggleDesktop() {
        val t = currentOrNull() ?: return
        t.desktop = !t.desktop
        t.autoDesktopSite = null
        applyClientIdentity(t.web.settings, t.desktop, true)
        if (t.url.isNotEmpty()) t.web.reload()
        toast(if (t.desktop) "Desktop site on" else "Mobile site on")
    }

    private fun clearData() {
        val labels = arrayOf("Browsing history", "Recent searches", "Cookies & site data", "Cached files", "Saved site permissions")
        val checked = booleanArrayOf(true, true, false, true, false)
        val (d, box) = newSheet(ViewGroup.LayoutParams.WRAP_CONTENT)
        sheetHandle(box)
        sheetTitle(box, "Clear browsing data")

        for (i in labels.indices) {
            val check = icon("check", SKY).apply {
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                visibility = if (checked[i]) View.VISIBLE else View.INVISIBLE
            }
            lateinit var row: LinearLayout
            row = cardRow(labels[i], null, check, checked[i]) {
                checked[i] = !checked[i]
                check.visibility = if (checked[i]) View.VISIBLE else View.INVISIBLE
                row.background = surfaceDrawable(
                    if (checked[i]) SKY_TINT else BAR,
                    18f,
                    if (checked[i]) SKY else HAIRLINE,
                    1
                )
            }
            box.addView(row, rowLp())
        }

        val btnLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        btnLp.topMargin = dp(6)
        box.addView(pillButton("Clear selected", true) {
            d.dismiss()
            if (checked[0]) saveList("history", emptyList())
            if (checked[1]) prefs.edit().remove("recent_searches").apply()
            if (checked[2]) {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            }
            if (checked[3]) currentOrNull()?.web?.clearCache(true)
            if (checked[4]) {
                prefs.edit().remove("site_perms").apply()
                GeolocationPermissions.getInstance().clearAll()
            }
            toast("Browsing data cleared")
        }, btnLp)
        d.show()
    }

    private fun loadList(key: String): MutableList<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        try {
            val arr = JSONArray(prefs.getString(key, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Pair(o.optString("t"), o.optString("u")))
            }
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveList(key: String, list: List<Pair<String, String>>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(JSONObject().put("t", p.first).put("u", p.second))
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun addHistory(title: String, url: String) {
        val list = loadList("history")
        list.removeAll { it.second == url }
        list.add(0, Pair(title, url))
        if (list.size > 200) list.subList(200, list.size).clear()
        saveList("history", list)
    }

    private fun updateHistoryTitle(url: String, title: String) {
        val list = loadList("history")
        val i = list.indexOfFirst { it.second == url }
        if (i >= 0 && list[i].first != title) {
            list[i] = Pair(title, url)
            saveList("history", list)
        }
    }

    // ---- Google Drive backup & restore (appDataFolder, user's own Drive) ----

    private fun showDriveBackupSheet() {
        val (d, box) = newSheet(ViewGroup.LayoutParams.WRAP_CONTENT)
        sheetHandle(box)
        sheetTitle(box, "Google Drive backup", 4)
        val sub = TextView(this)
        sub.text = "Saves bookmarks, history, feeds and settings privately in your own Google Drive."
        sub.textSize = 13f
        sub.setTextColor(MUTE)
        sub.setPadding(dp(4), 0, dp(4), dp(14))
        box.addView(sub)

        val last = prefs.getLong("drive_last_backup", 0L)
        if (last > 0L) {
            val stamp = DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            val badge = TextView(this)
            badge.text = "Last backed up " + stamp
            badge.textSize = 12f
            badge.setTextColor(SKY)
            badge.setPadding(dp(4), 0, dp(4), dp(12))
            box.addView(badge)
        }

        val bkIcon = icon("cloud", SKY).apply { layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)) }
        box.addView(cardRow("Back up now", "Upload a fresh copy to Google Drive", bkIcon, true) {
            d.dismiss()
            beginDriveAction(DriveAction.BACKUP)
        }, rowLp())

        val rsIcon = icon("download", INK).apply { layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)) }
        box.addView(cardRow("Restore from Drive", "Replace local data with your saved backup", rsIcon, false) {
            d.dismiss()
            dlg()
                .setTitle("Restore from Google Drive?")
                .setMessage("This will replace your current bookmarks, history, feeds and settings with the backup in your Google Drive.")
                .setPositiveButton("Restore") { _, _ -> beginDriveAction(DriveAction.RESTORE) }
                .setNegativeButton("Cancel", null)
                .show()
        }, rowLp(0))
        d.show()
    }

    private fun beginDriveAction(action: DriveAction) {
        if (!DriveBackup.isConfigured()) {
            toast("Set WEB_CLIENT_ID in DriveBackup.kt first")
            return
        }
        toast("Connecting to Google Drive…")
        lifecycleScope.launch {
            when (val auth = DriveBackup.requestAccessToken(this@MainActivity)) {
                is DriveBackup.AuthOutcome.Token -> runDriveAction(action, auth.accessToken)
                is DriveBackup.AuthOutcome.NeedsConsent -> {
                    pendingDriveAction = action
                    driveConsent.launch(auth.request)
                }
                is DriveBackup.AuthOutcome.Failed -> toast("Google Drive sign-in failed")
            }
        }
    }

    private fun runDriveAction(action: DriveAction, token: String) {
        lifecycleScope.launch {
            when (action) {
                DriveAction.BACKUP -> {
                    toast("Backing up…")
                    val ok = DriveBackup.uploadBackup(token, buildBackupPayload())
                    if (ok) {
                        prefs.edit().putLong("drive_last_backup", System.currentTimeMillis()).apply()
                        toast("Backed up to Google Drive")
                    } else {
                        toast("Backup failed")
                    }
                }
                DriveAction.RESTORE -> {
                    toast("Restoring…")
                    val json = DriveBackup.downloadBackup(token)
                    if (json == null) {
                        toast("No backup found or restore failed")
                    } else if (applyBackupPayload(json)) {
                        toast("Backup restored")
                    } else {
                        toast("Backup file could not be read")
                    }
                }
            }
        }
    }

    private fun buildBackupPayload(): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("createdAt", System.currentTimeMillis())
        root.put("bookmarks", JSONArray(prefs.getString("bookmarks", "[]")))
        root.put("history", JSONArray(prefs.getString("history", "[]")))
        root.put("recent_searches", JSONArray(prefs.getString("recent_searches", "[]")))
        root.put("custom_news_feeds", JSONArray(prefs.getString("custom_news_feeds", "[]")))
        root.put("custom_video_feeds", JSONArray(prefs.getString("custom_video_feeds", "[]")))
        val settings = JSONObject()
        prefs.getString("search", null)?.let { settings.put("search", it) }
        prefs.getString("tld", null)?.let { settings.put("tld", it) }
        prefs.getString("home_theme", null)?.let { settings.put("home_theme", it) }
        settings.put("icons", prefs.getBoolean("icons", true))
        settings.put("adblock", adBlockOn)
        settings.put("adblock_paused", JSONArray(pausedHosts.toList()))
        settings.put("tpc", thirdPartyCookies())
        settings.put("news_open", isSecOpen("news_open"))
        settings.put("reader_suggest", suggestReader())
        settings.put("text_zoom", getTextZoom())
        settings.put("site_settings", JSONObject(prefs.getString("site_settings", "{}") ?: "{}"))
        root.put("settings", settings)
        return root.toString()
    }

    private fun applyBackupPayload(raw: String): Boolean {
        val root = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return false
        }
        val edit = prefs.edit()
        for (k in listOf("bookmarks", "history", "recent_searches", "custom_news_feeds", "custom_video_feeds")) {
            root.optJSONArray(k)?.let { edit.putString(k, it.toString()) }
        }
        val s = root.optJSONObject("settings")
        if (s != null) {
            if (s.has("search")) edit.putString("search", s.optString("search"))
            if (s.has("tld")) edit.putString("tld", s.optString("tld"))
            if (s.has("home_theme")) edit.putString("home_theme", s.optString("home_theme"))
            if (s.has("icons")) edit.putBoolean("icons", s.optBoolean("icons", true))
            if (s.has("adblock")) edit.putBoolean("adblock", s.optBoolean("adblock", true))
            if (s.has("tpc")) edit.putBoolean("tpc", s.optBoolean("tpc", true))
            if (s.has("news_open")) edit.putBoolean("news_open", s.optBoolean("news_open", false))
            if (s.has("reader_suggest")) edit.putBoolean("reader_suggest", s.optBoolean("reader_suggest", true))
            if (s.has("text_zoom")) edit.putInt("text_zoom", s.optInt("text_zoom", 100).coerceIn(75, 200))
            s.optJSONObject("site_settings")?.let { edit.putString("site_settings", it.toString()) }
            s.optJSONArray("adblock_paused")?.let { arr ->
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) set.add(arr.optString(i))
                edit.putStringSet("adblock_paused", set)
            }
        }
        edit.apply()
        loadAdBlockSettings()
        val zoom = getTextZoom()
        for (t in tabs) {
            t.web.settings.textZoom = zoom
            if (!t.priv) CookieManager.getInstance().setAcceptThirdPartyCookies(t.web, thirdPartyCookies())
        }
        reloadStartIfShown()
        refreshNews()
        refreshVideos()
        return true
    }

    // ---- Site permissions (remembered per origin) ----

    private fun getSitePermission(origin: String, type: String): String {
        return try {
            val root = JSONObject(prefs.getString("site_perms", "{}"))
            root.optJSONObject(origin)?.optString(type, "ask") ?: "ask"
        } catch (e: Exception) {
            "ask"
        }
    }

    private fun setSitePermission(origin: String, type: String, state: String) {
        try {
            val root = JSONObject(prefs.getString("site_perms", "{}"))
            val site = root.optJSONObject(origin) ?: JSONObject()
            if (state == "ask") site.remove(type) else site.put(type, state)
            if (site.length() == 0) root.remove(origin) else root.put(origin, site)
            prefs.edit().putString("site_perms", root.toString()).apply()
        } catch (e: Exception) {
        }
    }

    // ---- Per-site settings & text size ----

    private fun getTextZoom(): Int = prefs.getInt("text_zoom", 100).coerceIn(75, 200)

    private fun setTextZoom(zoom: Int) {
        val z = zoom.coerceIn(75, 200)
        prefs.edit().putInt("text_zoom", z).apply()
        for (t in tabs) t.web.settings.textZoom = z
        toast("Text size: $z%")
    }

    private fun chooseTextZoom() {
        val levels = listOf(85, 100, 115, 130, 150)
        val idx = levels.indexOf(getTextZoom()).let { if (it < 0) 1 else it }
        showChoiceSheet("Text size", levels.map { "$it%" }, idx) { i -> setTextZoom(levels[i]) }
    }

    private fun getSiteSettingsMap(): JSONObject {
        return try {
            JSONObject(prefs.getString("site_settings", "{}"))
        } catch (e: Exception) {
            JSONObject()
        }
    }

    private fun isHostAdBlockEnabled(host: String?): Boolean {
        if (!adBlockOn) return false
        if (host == null) return true
        val site = getSiteSettingsMap().optJSONObject(host)
        if (site != null && site.has("adblock")) return site.optBoolean("adblock", true)
        return !pausedHosts.contains(host)
    }

    private fun isHostJsEnabled(host: String?): Boolean {
        if (host == null) return true
        val site = getSiteSettingsMap().optJSONObject(host)
        return site?.optBoolean("js", true) ?: true
    }

    private fun setSiteSetting(host: String, key: String, value: Boolean) {
        try {
            val root = getSiteSettingsMap()
            val site = root.optJSONObject(host) ?: JSONObject()
            site.put(key, value)
            root.put(host, site)
            prefs.edit().putString("site_settings", root.toString()).apply()
        } catch (e: Exception) {
        }
    }

    private fun applySiteSettingsForUrl(tab: Tab, url: String) {
        val host = hostOf(url)
        tab.web.settings.javaScriptEnabled = isHostJsEnabled(host)
    }

    private fun showSiteSettingsDialog() {
        val t = currentOrNull() ?: return
        val host = hostOf(t.url)
        if (host == null) {
            toast("Open a website first")
            return
        }
        val origin = Uri.parse(t.url).let { (it.scheme ?: "https") + "://" + host }
        val (d, box) = newSheet(ViewGroup.LayoutParams.WRAP_CONTENT)
        sheetHandle(box)
        sheetTitle(box, host)

        fun toggleRow(title: String, state: () -> Boolean, label: (Boolean) -> String, onToggle: () -> Unit) {
            val chip = stateChip(label(state()), state())
            val row = cardRow(title, null, chip, false) {
                onToggle()
                val on = state()
                chip.text = label(on)
                chip.setTextColor(if (on) SKY else MUTE)
                chip.background = surfaceDrawable(
                    if (on) SKY_TINT else BAR,
                    999f,
                    if (on) SKY else HAIRLINE,
                    1
                )
            }
            box.addView(row, rowLp())
        }

        toggleRow("Ad & tracker blocking", { isHostAdBlockEnabled(host) }, { if (it) "ON" else "OFF" }) {
            val next = !isHostAdBlockEnabled(host)
            setSiteSetting(host, "adblock", next)
            val set = pausedHosts.toMutableSet()
            if (next) set.remove(host) else set.add(host)
            prefs.edit().putStringSet("adblock_paused", set).apply()
            pausedHosts = set
            reloadCurrent()
        }

        toggleRow("JavaScript", { isHostJsEnabled(host) }, { if (it) "ALLOWED" else "BLOCKED" }) {
            val next = !isHostJsEnabled(host)
            setSiteSetting(host, "js", next)
            t.web.settings.javaScriptEnabled = next
            reloadCurrent()
        }

        val permTypes = listOf("location" to "Location", "camera" to "Camera", "microphone" to "Microphone")
        val states = listOf("ask", "allow", "block")
        for ((type, label) in permTypes) {
            fun cur() = getSitePermission(origin, type)
            val chip = stateChip(cur().uppercase(), cur() == "allow")
            val row = cardRow(label, "Tap to cycle Ask / Allow / Block", chip, false) {
                val next = states[(states.indexOf(cur()) + 1) % states.size]
                setSitePermission(origin, type, next)
                if (type == "location") {
                    if (next == "allow") GeolocationPermissions.getInstance().allow(origin)
                    else GeolocationPermissions.getInstance().clear(origin)
                }
                val allow = next == "allow"
                chip.text = next.uppercase()
                chip.setTextColor(if (allow) SKY else MUTE)
                chip.background = surfaceDrawable(
                    if (allow) SKY_TINT else BAR,
                    999f,
                    if (allow) SKY else HAIRLINE,
                    1
                )
            }
            box.addView(row, rowLp())
        }

        val clrLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        clrLp.topMargin = dp(4)
        box.addView(pillButton("Clear site cookies & data", false) {
            d.dismiss()
            val cm = CookieManager.getInstance()
            val cookies = cm.getCookie(origin)
            if (cookies != null) {
                for (pair in cookies.split(";")) {
                    val name = pair.substringBefore("=").trim()
                    if (name.isNotEmpty()) cm.setCookie(origin, "$name=; Max-Age=0")
                }
                cm.flush()
            }
            WebStorage.getInstance().deleteOrigin(origin)
            GeolocationPermissions.getInstance().clear(origin)
            setSitePermission(origin, "location", "ask")
            setSitePermission(origin, "camera", "ask")
            setSitePermission(origin, "microphone", "ask")
            reloadCurrent()
            toast("Cleared data for $host")
        }, clrLp)
        d.show()
    }
}
