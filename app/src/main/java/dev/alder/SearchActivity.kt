package dev.alder

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** More complete title matches lead; ties retain the installed add-ons' order. */
internal fun <T> rankSearchTitles(items: List<T>, query: String, rating: (T) -> Double? = { null }, title: (T) -> String): List<T> {
    fun words(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    val wanted = words(query)
    if (wanted.isEmpty()) return items
    val articles = setOf("the", "a", "an")
    // "matrix" finds "The Matrix" as fully as the short film "Matrix"; then the better-rated title goes first.
    return items.sortedWith(compareBy<T> { item ->
        val actual = words(title(item)).let { if (wanted.first() !in articles && it.firstOrNull() in articles) it.drop(1) else it }
        when {
            actual == wanted -> 0
            actual.take(wanted.size) == wanted -> 1
            wanted.all { it in actual } -> 2
            actual.joinToString(" ").contains(wanted.joinToString(" ")) -> 3
            else -> 4
        }
    }.thenByDescending { rating(it) ?: 0.0 })
}

/**
 * Scales a title logo proportionally (both up and down) to fit crisply inside [maxW] × [maxH].
 * Returns `0 to 0` when any dimension is non-positive.
 */
internal fun fitLogoBounds(srcW: Int, srcH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
    if (srcW <= 0 || srcH <= 0 || maxW <= 0 || maxH <= 0) return 0 to 0
    val scale = minOf(maxW.toDouble() / srcW.toDouble(), maxH.toDouble() / srcH.toDouble())
    val w = (srcW * scale).roundToInt().coerceIn(1, maxW)
    val h = (srcH * scale).roundToInt().coerceIn(1, maxH)
    return w to h
}

/** True when a logo has thin or dominant dark neutral lettering (e.g. black text with a colored accent) that vanishes on the dark scrim. */
internal fun needsDarkLogoLift(pixels: IntArray): Boolean {
    var opaque = 0
    var darkNeutral = 0
    var brightNeutral = 0
    for (argb in pixels) {
        val a = argb ushr 24 and 0xFF
        if (a < 64) continue
        opaque++
        val r = argb ushr 16 and 0xFF
        val g = argb ushr 8 and 0xFF
        val b = argb and 0xFF
        val chroma = maxOf(r, g, b) - minOf(r, g, b)
        val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        if (chroma <= 55) {
            if (lum < 0.32) darkNeutral++
            else if (lum >= 0.55) brightNeutral++
        }
    }
    return opaque > 0 && darkNeutral * 100 / opaque >= 12 && darkNeutral > brightNeutral
}

/** Lifts dark neutral logo pixels toward warm white while leaving bright and saturated accent colors untouched. */
internal fun liftDarkLogoPixel(argb: Int): Int {
    val a = argb ushr 24 and 0xFF
    if (a < 8) return argb
    val r = argb ushr 16 and 0xFF
    val g = argb ushr 8 and 0xFF
    val b = argb and 0xFF
    val chroma = maxOf(r, g, b) - minOf(r, g, b)
    val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
    if (chroma <= 55 && lum < 0.38) {
        val t = (1.0 - lum / 0.38).coerceIn(0.0, 1.0)
        val nr = (r + (243 - r) * t).roundToInt().coerceIn(0, 255)
        val ng = (g + (238 - g) * t).roundToInt().coerceIn(0, 255)
        val nb = (b + (230 - b) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (nr shl 16) or (ng shl 8) or nb
    }
    return argb
}

/**
 * What a render of [sections] shows, in order: the same key means the same rows, so a late add-on that adds nothing
 * redraws nothing. Each card is given by its id, poster and name, so a preferred add-on's answer with another poster
 * for the same title still redraws.
 */
internal fun searchRenderKey(sections: Map<String, List<String>>, query: String): String =
    query + "|" + sections.entries.joinToString("|") { (label, cards) -> label + ":" + cards.joinToString(",") }

internal fun <T> searchAnswersInAddonOrder(answers: Array<List<T>?>): List<T> = answers.filterNotNull().flatten()

// An AI search add-on takes longer than 5 s; the screen waits slightly past the add-on timeout so late answers render.
internal const val SEARCH_TIMEOUT_MS = 20_000
internal const val SEARCH_WAIT = SEARCH_TIMEOUT_MS + 5_000L

/**
 * Enter in the search field belongs to the search. Both actions are taken so TextView never runs its default Enter
 * focus search, which crashed in touch mode where our keyboard keys can't take focus.
 */
internal fun searchFieldEnter(focused: Boolean, keyCode: Int, action: Int, noModifiers: Boolean): Boolean =
    focused && noModifiers && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
        (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP)

/**
 * Full-width House Lights cinema search: streamlined top search + recents strip, high-contrast widescreen hero with
 * fixed-height bottom-aligned title logos, and edge-to-edge poster rails.
 */
class SearchActivity : Screen() {
    private lateinit var art: ImageView
    private lateinit var artBack: ImageView
    private lateinit var searchIcon: ImageView
    private lateinit var input: EditText
    private lateinit var clearSearch: View
    private var micButton: View? = null
    private lateinit var resultCount: TextView
    private lateinit var statusPill: TextView
    private var persistentStatus: String? = null
    private var focusedRecentCount = 0
    private lateinit var recentScroll: HorizontalScrollView
    private lateinit var recentRow: LinearLayout
    private lateinit var results: LinearLayout
    private lateinit var resultsScroll: ScrollView
    private lateinit var hero: View
    private lateinit var heroLogo: ImageView
    private lateinit var heroName: TextView
    private lateinit var heroFacts: TextView
    private lateinit var heroRatings: LinearLayout
    private lateinit var heroAbout: TextView
    private lateinit var field: LinearLayout
    private lateinit var headerBar: View
    private lateinit var nav: LinearLayout
    private var navTabIds = emptyList<String>()
    private val cards = mutableListOf<MediaCardView>()
    private var firstRowCards = emptyList<MediaCardView>()
    private var firstResult: View? = null
    private var resultsAction: View? = null
    private var focused: Meta? = null
    private var rendered: String? = null // [searchRenderKey] of what's on screen
    private var request = 0
    private var userMovedFocus = false
    private var imeShownOnLaunch = false
    private var skeletonAnim: ObjectAnimator? = null
    private val searchTasks = mutableListOf<Future<*>>()
    private val typed = Runnable {
        val q = input.text.toString().trim()
        if (q.isEmpty() || q.length >= MIN_AUTO_SEARCH_LEN) search(false)
    }
    override val backdrop get() = art

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (authKey == null) return finish()
        art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        artBack = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val width = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val height = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(BASE); clipChildren = false }
        root.addView(artBack, FrameLayout.LayoutParams(-1, -1))
        root.addView(art, FrameLayout.LayoutParams(-1, -1))

        // Three-layer cinema scrim: guarantees crisp legibility even over bright yellow/white anime backdrops
        // while letting the right side of the artwork breathe.
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF50E0C0A.toInt(), 0xE60E0C0A.toInt(), 0xAD0E0C0A.toInt(), 0x260E0C0A)
            )
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xFF0E0C0A.toInt(), 0xF00E0C0A.toInt(), 0xA80E0C0A.toInt(), 0x000E0C0A)
            )
        }, FrameLayout.LayoutParams(-1, dp(315), Gravity.BOTTOM))
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC0E0C0A.toInt(), 0x660E0C0A, 0x000E0C0A)
            )
        }, FrameLayout.LayoutParams(-1, dp(136), Gravity.TOP))

        headerBar = header().apply { alpha = NAV_REST_ALPHA }
        root.addView(headerBar, FrameLayout.LayoutParams(-1, dp(HEADER_H)))

        // Compact search + recent queries strip with generous breathing room above the hero.
        val searchStrip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        field = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        searchIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(TEXT_2)
        }
        field.addView(searchIcon, LinearLayout.LayoutParams(dp(14), dp(14)))
        input = EditText(this).apply {
            id = View.generateViewId()
            hint = getString(R.string.nav_search)
            setHintTextColor(TEXT_3)
            setTextColor(TEXT)
            textSize = 14f
            typeface = text("", BODY).typeface
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isFocusable = true
            isFocusableInTouchMode = true
            showSoftInputOnFocus = true
            background = null
            setPadding(dp(8), 0, dp(4), 0)
            setSelectAllOnFocus(false)
            setOnClickListener { showIme() }
        }
        field.addView(input, LinearLayout.LayoutParams(0, dp(32), 1f))
        resultCount = text("", SMALL, color = TEXT_2).apply {
            maxLines = 1
            setPadding(dp(4), 0, dp(4), 0)
        }
        field.addView(resultCount)
        val clear = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(TEXT_2)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = getString(R.string.search_clear)
            visibility = View.GONE
            rowFocus(11)
            setOnClickListener {
                input.setText("")
                main.removeCallbacks(typed)
                search(false)
                input.requestFocus()
            }
        }
        field.addView(clear, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) })
        clearSearch = clear
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            val mic = ImageView(this).apply {
                id = View.generateViewId()
                setImageResource(R.drawable.ic_mic)
                imageTintList = ColorStateList.valueOf(TEXT_2)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                contentDescription = getString(R.string.nav_search)
                rowFocus(11)
                setOnClickListener {
                    hideIme()
                    runCatching {
                        startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        }, VOICE_REQUEST)
                    }
                }
            }
            field.addView(mic, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) })
            micButton = mic
        }

        val fieldRest = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(0xB814110E.toInt())
            setStroke(dp(1), 0x24FFF0DC)
        }
        val fieldFocused = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(0xE6221C17.toInt())
            setStroke(dp(1), TUNGSTEN_RIM)
        }
        field.background = fieldRest
        input.setOnFocusChangeListener { _, has ->
            field.background = if (has) fieldFocused else fieldRest
            searchIcon.imageTintList = ColorStateList.valueOf(if (has) TUNGSTEN else TEXT_2)
            field.elevation = if (has) dp(6).toFloat() else 0f
            if (has && android.os.Build.VERSION.SDK_INT >= 28) field.outlineSpotShadowColor = TUNGSTEN_GLOW
            if (!has) hideIme()
        }
        searchStrip.addView(field, LinearLayout.LayoutParams(dp(264), dp(32)))

        recentRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(4), dp(2))
        }
        recentScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            clipChildren = false
            clipToPadding = false
            addView(recentRow, FrameLayout.LayoutParams(-2, -2))
        }
        searchStrip.addView(recentScroll, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })

        statusPill = text("", 11.5f, color = TUNGSTEN).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(260)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xD91E1813.toInt())
                setStroke(dp(1), 0x3DF3D9B1)
            }
            visibility = View.GONE
        }
        searchStrip.addView(statusPill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })

        root.addView(searchStrip, FrameLayout.LayoutParams(dp((width - PAD * 2).toInt()), dp(34)).apply {
            leftMargin = dp(PAD); topMargin = dp(74)
        })
        showRecent()

        // Full-width left-anchored cinematic hero with fixed-height title/logo box so metadata never jumps.
        heroLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            visibility = View.GONE
        }
        heroName = text("", SERIF_HERO, serif = true).onArt().apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(500)
        }
        val titleSlot = FrameLayout(this).apply {
            addView(heroName, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
            addView(heroLogo, FrameLayout.LayoutParams(dp(HERO_LOGO_W), dp(HERO_LOGO_H), Gravity.BOTTOM or Gravity.START))
        }
        heroFacts = text("", 13f, color = TEXT).onArt().apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        heroRatings = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heroAbout = text("", 13.5f, color = TEXT_2).onArt().apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        hero = column(Gravity.START).apply {
            addView(titleSlot, LinearLayout.LayoutParams(-1, dp(HERO_LOGO_H)))
            addView(LinearLayout(this@SearchActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(heroFacts)
                addView(heroRatings)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(heroAbout, LinearLayout.LayoutParams(dp(480), -2).apply { topMargin = dp(6) })
            visibility = View.INVISIBLE
        }
        root.addView(hero, FrameLayout.LayoutParams(dp(520), -2).apply {
            leftMargin = dp(PAD); topMargin = dp(HERO_TOP)
        })

        // Edge-to-edge full-width poster rails (8 full posters visible with generous margins).
        results = column(Gravity.START).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(36))
        }
        resultsScroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0
        }.apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            clipChildren = false
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
            addView(results, FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(resultsScroll, FrameLayout.LayoutParams(-1, dp((height - RESULTS_TOP).toInt())).apply {
            topMargin = dp(RESULTS_TOP)
        })

        window.setBackgroundDrawable(null)
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ ->
            userMovedFocus = true
            headerBar.animate().alpha(if (headerBar.hasFocus()) 1f else NAV_REST_ALPHA).setDuration(FOCUS_MS).start()
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                ++request
                cancelSearchTasks()
                main.removeCallbacks(typed)
                main.postDelayed(typed, TYPING_PAUSE)
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            hideIme()
            main.removeCallbacks(typed)
            search(true)
            true
        }
        window.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        )
        input.post { input.requestFocus() }
        search(false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !imeShownOnLaunch && ::input.isInitialized) {
            imeShownOnLaunch = true
            input.post {
                if (currentFocus === input || input.requestFocus()) showIme()
            }
        }
    }

    private fun showIme() {
        input.requestFocus()
        // FireTVIME ignores SHOW_IMPLICIT; flag 0 sends SHOW_EXPLICIT so the Fire OS keyboard opens reliably.
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (!imm.showSoftInput(input, 0)) {
            input.postDelayed({
                if (!isFinishing && currentFocus === input) {
                    imm.showSoftInput(input, 0)
                }
            }, 120L)
        }
    }

    private fun hideIme() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
    }

    override fun onResume() {
        super.onResume()
        if (::nav.isInitialized) updateNavTabs()
    }

    // The add-ons' catalog types, for Live and the per-type tabs that Home shows too.
    private var catalogTypes: List<String> = emptyList()

    private fun header(): View {
        val profile = Profiles.active(this)
        val bar = FrameLayout(this).apply { setPadding(dp(PAD), dp(16), dp(PAD), dp(6)) }
        val avatar = text(profileInitial(profile?.name), SMALL, bold = true, color = TUNGSTEN).apply {
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.nav_profile)
            val rest = glassOver(this, 15, shade = FROST_NAV)
            fun style(focused: Boolean) {
                background = if (focused) glass(15, true) else rest
                setTextColor(TUNGSTEN)
                grow(focused).start()
            }
            style(false)
            isFocusable = true
            setOnFocusChangeListener { _, has -> style(has) }
            setOnClickListener {
                val pendingUpdate = Updates.available(this@SearchActivity)
                val items = buildList {
                    if (pendingUpdate != null) add(getString(R.string.menu_install_update, pendingUpdate.version))
                    add(getString(R.string.menu_switch_profile))
                    add(getString(R.string.menu_settings))
                }
                choose(profile?.name ?: getString(R.string.nav_profile), items) { picked ->
                    val offset = if (pendingUpdate != null) 1 else 0
                    when {
                        pendingUpdate != null && picked == 0 -> installUpdate(pendingUpdate)
                        picked == offset -> {
                            startActivity(Intent(this@SearchActivity, ProfilesActivity::class.java).putExtra("pick", true))
                            finish()
                        }
                        picked == offset + 1 -> startActivity(Intent(this@SearchActivity, SettingsActivity::class.java))
                    }
                }
            }
        }
        bar.addView(avatar, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))

        nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(3), dp(4), dp(3))
            background = glassOver(this, 18, shade = FROST_NAV)
        }
        val searchIconView = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(TUNGSTEN)
        }
        val activeDot = View(this).apply {
            background = rounded(TUNGSTEN, 2)
        }
        val searchBtn = FrameLayout(this).apply {
            contentDescription = getString(R.string.nav_search)
            isFocusable = true
            addView(searchIconView, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            addView(activeDot, FrameLayout.LayoutParams(dp(4), dp(4), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(2)
            })
            setOnFocusChangeListener { _, has ->
                background = if (has) glass(15, true) else null
                searchIconView.imageTintList = ColorStateList.valueOf(if (has) TEXT else TUNGSTEN)
            }
            setOnClickListener {
                input.requestFocus()
                showIme()
            }
        }
        nav.addView(searchBtn, LinearLayout.LayoutParams(dp(36), dp(28)))
        updateNavTabs()
        authKey?.let { key ->
            background({ Stremio.savedAddons(key) ?: Stremio.addons(key) }) { r ->
                val addons = r.getOrNull() ?: return@background
                catalogTypes = addons.flatMap { a -> a.catalogs.map { it.type } }
                updateNavTabs()
            }
        }
        bar.addView(nav, FrameLayout.LayoutParams(-2, dp(34), Gravity.CENTER))

        bar.addView(TextClock(this).apply {
            format12Hour = "h:mm a"
            format24Hour = "HH:mm"
            textSize = SMALL
            setTextColor(TEXT_2)
            typeface = text("", SMALL).typeface
        }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        return bar
    }

    private fun updateNavTabs() {
        // The page goes to MainActivity by its English name; the bar shows it in the viewer's language.
        val pages = mapOf(
            "home" to ("Home" to getString(R.string.tab_home)),
            "discover" to ("Discover" to getString(R.string.tab_discover)),
            "shows" to ("Shows" to getString(R.string.tab_shows)),
            "movies" to ("Movies" to getString(R.string.tab_movies)),
            "live" to ("Live" to getString(R.string.tab_live)),
            "library" to ("My Atalaya" to getString(R.string.tab_my_list)),
        )
        val visible = orderTabs(Settings.tabOrder(this), tabsFor(catalogTypes)).filter { Settings.tabShown(this, it) }
        val ids = listOf("home") + visible
        if (ids == navTabIds) return
        val focusedId = nav.focusedChild?.let { navTabIds.getOrNull(nav.indexOfChild(it) - 1) }
        navTabIds = ids
        nav.removeViews(1, nav.childCount - 1)
        ids.forEach { id ->
            // A per-type tab ("type:anime") goes to Home's page of that type, which Home names by the type.
            val (page, words) = pages[id] ?: id.removePrefix("type:").let { it to typeTabName(this, it) }
            nav.addView(text(words, BODY, color = TEXT_2).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                isFocusable = true
                setOnFocusChangeListener { _, has ->
                    background = if (has) glass(18, true) else null
                    setTextColor(if (has) TEXT else TEXT_2)
                }
                setOnClickListener {
                    startActivity(Intent(this@SearchActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("page", page))
                    finish()
                }
            }, LinearLayout.LayoutParams(-2, dp(30)).apply { marginStart = dp(4) })
        }
        if (focusedId != null) nav.getChildAt(ids.indexOf(focusedId) + 1).requestFocus()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VOICE_REQUEST && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim() ?: return
            input.setText(spoken)
            input.setSelection(spoken.length)
            main.removeCallbacks(typed)
            search(true)
        }
    }

    private fun firstRecentChip(): View? =
        (0 until recentRow.childCount).map { recentRow.getChildAt(it) }.firstOrNull { it.isFocusable }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::input.isInitialized && currentFocus === input && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER && event.hasNoModifiers()) {
            if (event.action == KeyEvent.ACTION_UP) showIme()
            return true
        }
        if (::input.isInitialized && searchFieldEnter(currentFocus === input, event.keyCode, event.action, event.hasNoModifiers())) {
            if (event.action == KeyEvent.ACTION_UP) {
                hideIme()
                main.removeCallbacks(typed)
                search(true)
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val focus = currentFocus
            val mic = micButton
            val onSearchBar = focus === input || focus === clearSearch || (mic != null && focus === mic)
            val onRecents = recentRow.hasFocus()
            if (event.keyCode == KeyEvent.KEYCODE_BACK &&
                (resultsScroll.hasFocus() || onRecents || headerBar.hasFocus() || focus === clearSearch || (mic != null && focus === mic))) {
                if (input.requestFocus()) return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                when {
                    focus === input -> {
                        val next = when {
                            clearSearch.visibility == View.VISIBLE -> clearSearch
                            mic != null -> mic
                            else -> firstRecentChip()
                        }
                        if (next?.requestFocus() == true) return true
                    }
                    focus === clearSearch -> {
                        val next = mic ?: firstRecentChip()
                        if (next?.requestFocus() == true) return true
                    }
                    mic != null && focus === mic -> {
                        if (firstRecentChip()?.requestFocus() == true) return true
                    }
                }
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                when {
                    mic != null && focus === mic -> {
                        val prev = if (clearSearch.visibility == View.VISIBLE) clearSearch else input
                        if (prev.requestFocus()) return true
                    }
                    focus === clearSearch -> {
                        if (input.requestFocus()) return true
                    }
                    onRecents && focus === firstRecentChip() -> {
                        val prev = mic ?: if (clearSearch.visibility == View.VISIBLE) clearSearch else input
                        if (prev.requestFocus()) return true
                    }
                }
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && (onSearchBar || onRecents)) {
                hideIme()
                if ((firstResult ?: resultsAction)?.requestFocus() == true) return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && focus != null && focus in firstRowCards) {
                if (input.requestFocus()) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun recentKey() = "recent:${Profiles.active(this)?.id.orEmpty()}"

    private fun recent() = getSharedPreferences("search", MODE_PRIVATE).getString(recentKey(), "").orEmpty()
        .split("\n").filter { it.isNotBlank() }

    private fun remember(query: String) {
        val values = (listOf(query) + recent().filterNot { it.equals(query, ignoreCase = true) }).take(RECENT)
        getSharedPreferences("search", MODE_PRIVATE).edit().putString(recentKey(), values.joinToString("\n")).apply()
        showRecent()
    }

    private fun renderStatusPill() {
        val shown = if (focusedRecentCount > 0) getString(R.string.search_hold_to_remove) else persistentStatus
        if (shown.isNullOrBlank()) {
            statusPill.visibility = View.GONE
        } else {
            statusPill.text = shown
            statusPill.visibility = View.VISIBLE
        }
    }

    private fun setStatus(message: String?) {
        persistentStatus = message
        renderStatusPill()
    }

    private fun showRecent(restoreFocus: Boolean = false) {
        focusedRecentCount = 0
        renderStatusPill()
        recentRow.removeAllViews()
        val values = recent().take(RECENT)
        if (values.isEmpty()) {
            recentScroll.visibility = View.GONE
            if (restoreFocus) input.requestFocus()
            return
        }
        recentScroll.visibility = View.VISIBLE
        recentRow.addView(caps(R.string.search_recent, TEXT_3).apply {
            setPadding(0, 0, dp(8), 0)
        }, LinearLayout.LayoutParams(-2, -2))
        var firstChip: View? = null
        values.forEach { query ->
            val chipView = chip(query).apply {
                textSize = 11.5f
                maxWidth = dp(132)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                contentDescription = getString(R.string.search_recent_hint, query)
                val existingFocus = onFocusChangeListener
                setOnFocusChangeListener { v, has ->
                    existingFocus?.onFocusChange(v, has)
                    focusedRecentCount = (focusedRecentCount + if (has) 1 else -1).coerceAtLeast(0)
                    renderStatusPill()
                }
                setOnClickListener {
                    input.setText(query)
                    input.setSelection(query.length)
                    main.removeCallbacks(typed)
                    search(true)
                }
                setOnLongClickListener {
                    choose(getString(R.string.search_remove_recent),
                        listOf(getString(R.string.search_remove_query, query), getString(R.string.action_cancel))) { picked ->
                        if (picked == 0) {
                            getSharedPreferences("search", MODE_PRIVATE).edit()
                                .putString(recentKey(), recent().filterNot { it == query }.joinToString("\n")).apply()
                            showRecent(restoreFocus = true)
                        }
                    }
                    true
                }
            }
            if (firstChip == null) firstChip = chipView
            recentRow.addView(chipView, LinearLayout.LayoutParams(-2, dp(24)).apply { marginEnd = dp(6) })
        }
        if (restoreFocus) (firstChip ?: input).requestFocus()
    }

    private fun resetBackdrop() {
        art.animate().cancel()
        art.tag = null
        art.setImageDrawable(null)
        artBack.setImageDrawable(null)
        art.alpha = 0f
        refrost()
    }

    private fun stopSkeleton() {
        skeletonAnim?.cancel()
        skeletonAnim = null
    }

    /** Subtle full-width poster silhouettes while fetching results, matching Miraya's warm obsidian palette. */
    private fun showLoading() {
        stopSkeleton()
        resultsAction = null
        results.removeAllViews()
        val row = LinearLayout(this).apply {
            setPadding(dp(PAD), dp(26), dp(PAD), 0)
            clipChildren = false
        }
        repeat(8) { idx ->
            val placeholder = View(this).apply {
                background = rounded(CARD_PLACEHOLDER, CARD_RADIUS)
            }
            row.addView(placeholder, LinearLayout.LayoutParams(dp(SEARCH_POSTER_W), dp(SEARCH_POSTER_H)).apply {
                if (idx > 0) marginStart = dp(CARD_GAP_RAIL)
            })
        }
        results.addView(row, LinearLayout.LayoutParams(-1, -2))
        skeletonAnim = ObjectAnimator.ofFloat(row, View.ALPHA, 0.32f, 0.72f).apply {
            duration = 650L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun showEmpty() {
        stopSkeleton()
        setStatus(null)
        resetBackdrop()
        hero.visibility = View.INVISIBLE
        results.removeAllViews()
        val clearBtn = pill(R.string.search_clear).apply {
            setOnClickListener {
                input.setText("")
                main.removeCallbacks(typed)
                search(false)
                input.requestFocus()
            }
        }
        resultsAction = clearBtn
        results.addView(column(Gravity.START,
            text(R.string.search_no_matches, BODY, color = TEXT),
            clearBtn.marginTop(14),
        ).apply {
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = glassOver(this, 14, shade = FROST_DENSE)
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(PAD); topMargin = dp(18) })
    }

    private fun showFailed(message: String, retry: () -> Unit): View {
        stopSkeleton()
        val card = failed(message, retry)
        resultsAction = card.getChildAt(1)
        results.addView(card, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(PAD); topMargin = dp(18) })
        return card
    }

    private fun cancelSearchTasks() {
        searchTasks.forEach { it.cancel(true) }
        searchTasks.clear()
    }

    private fun cacheKey(query: String): String =
        "${Profiles.active(this)?.id.orEmpty()}|${query.lowercase(Locale.ROOT)}"

    private fun search(moveFocus: Boolean, previous: Failure? = null) {
        val query = input.text.toString().trim()
        val token = ++request
        userMovedFocus = false
        cancelSearchTasks()
        stopSkeleton()
        setStatus(null)

        // Instant in-memory cache hit for repeated queries (avoids re-hitting slow add-ons on a second search).
        if (query.isNotEmpty() && previous == null) {
            val cached = synchronized(searchCache) {
                searchCache[cacheKey(query)]?.takeIf { System.currentTimeMillis() - it.savedAtMs < SEARCH_CACHE_TTL_MS }
            }
            if (cached != null) {
                render(cached.sections, query, moveFocus)
                return
            }
        }

        cards.forEach { it.unload() }
        firstRowCards = emptyList()
        firstResult = null
        resultsAction = null
        cards.clear()
        focused = null
        rendered = null
        hero.visibility = View.INVISIBLE
        resetBackdrop()
        resultsScroll.scrollTo(0, 0)
        resultCount.text = ""
        showLoading()
        if (query.isEmpty()) {
            background({
                val addons = Stremio.savedAddons(authKey.orEmpty()).orEmpty().ifEmpty { Stremio.addons(authKey.orEmpty()) }
                val catalogs = addons.flatMap { it.catalogs }
                    .filter { it.type == "movie" || it.type == "series" }
                // Popular or trending first, then any other; one that fails or comes back empty gives way to the next.
                var lastError: Throwable? = null
                val found = catalogs.sortedByDescending { it.name.contains("popular", true) || it.name.contains("trending", true) }
                    .take(4).asSequence()
                    .map { c ->
                        runCatching { c.addon.savedCatalog(c)?.takeIf { it.isNotEmpty() } ?: c.addon.catalog(c) }
                            .onFailure { lastError = it }
                            .getOrDefault(emptyList())
                            .filterNot { isAddonMessage(it.name) }.take(PER_TYPE)
                    }
                    .firstOrNull { it.isNotEmpty() }.orEmpty()
                if (found.isEmpty() && lastError != null) throw lastError!!
                found
            }) { answer ->
                if (token != request) return@background
                val error = answer.exceptionOrNull()
                if (error != null) FailureLog.record(FailureLog.Operation.SEARCH, failureOf(error))
                val titles = answer.getOrNull().orEmpty()
                if (titles.isEmpty()) {
                    results.removeAllViews()
                    val msg = error?.let { failureMessage(R.string.search_popular_unavailable, failureOf(it)) }
                        ?: getString(R.string.search_popular_unavailable)
                    showFailed(msg) { search(false) }
                } else render(linkedMapOf(getString(R.string.search_popular) to titles), "", false)
            }
            return
        }
        background({ Stremio.savedAddons(authKey.orEmpty()) ?: Stremio.addons(authKey.orEmpty()) }) { loaded ->
            if (token != request) return@background
            val allAddons = loaded.getOrElse {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.SEARCH, failure)
                results.removeAllViews()
                showFailed(failureMessage(R.string.search_unavailable, failure, source = "Stremio")) { search(true, failure) }
                return@background
            }
            val addons = allAddons.filter { it.hasSearchCatalogs }
            val answers = arrayOfNulls<List<Meta>>(addons.size)
            var completed = 0
            val failures = arrayOfNulls<Failure>(addons.size)
            var finished = false
            var movedInitialFocus = false
            fun update(final: Boolean = false) {
                if (token != request || finished) return
                val found = searchAnswersInAddonOrder(answers)
                    .filter { it.type == "movie" || it.type == "series" }
                    .filterNot { isAddonMessage(it.name) }
                    .distinctBy { it.type to it.id }
                val ranked = rankSearchTitles(found, query, rating = { it.rating?.toDoubleOrNull() }) { it.name }
                val sections = linkedMapOf(
                    getString(R.string.tab_movies) to ranked.filter { it.type == "movie" }.take(PER_TYPE),
                    getString(R.string.tab_shows) to ranked.filter { it.type == "series" }.take(PER_TYPE)
                ).filterValues { it.isNotEmpty() }
                val settled = final || completed == addons.size
                if (sections.isNotEmpty()) {
                    // Move focus to the first result right when the first fast add-on answers on explicit submit,
                    // instead of holding the user for 20+ s waiting on a slow add-on.
                    val focusNow = moveFocus && !movedInitialFocus && !userMovedFocus
                    if (focusNow) movedInitialFocus = true
                    render(sections, query, focusNow)
                }
                if (!settled) return
                val failure = searchFailure(failures.filterNotNull(), completed, addons.size)
                if (sections.isNotEmpty() && failure == null) {
                    synchronized(searchCache) {
                        searchCache[cacheKey(query)] = CachedSearch(sections, System.currentTimeMillis())
                    }
                }
                if (sections.isEmpty()) {
                    results.removeAllViews()
                    resultCount.text = ""
                }
                if (failure != null) {
                    FailureLog.record(FailureLog.Operation.SEARCH, failure)
                    if (sections.isEmpty()) {
                        val message = if (answers.all { it == null }) R.string.search_unavailable else R.string.search_incomplete
                        showFailed(failureMessage(message, failure)) { search(true, failure) }
                        if (moveFocus && !userMovedFocus) resultsAction?.requestFocus()
                    } else {
                        // Keep full-width rails uncluttered when partial results already arrived.
                        setStatus(failureMessage(R.string.search_incomplete, failure, advice = false))
                    }
                } else {
                    setStatus(null)
                    previous?.let { FailureLog.record(FailureLog.Operation.SEARCH, it, recovered = true) }
                    if (sections.isEmpty()) showEmpty()
                }
            }
            if (addons.isEmpty()) { update(true); return@background }
            main.postDelayed({ if (!isDestroyed && token == request) { update(true); finished = true } }, SEARCH_WAIT)
            addons.forEachIndexed { index, addon ->
                searchTasks += searchPool.submit {
                    val answer = runCatching { addon.searchCatalogs(query) }
                    main.post {
                        if (isDestroyed || token != request || finished) return@post
                        completed++
                        answer.fold({ (titles, error) ->
                            answers[index] = titles
                            failures[index] = error?.let(::failureOf)
                        }, { failures[index] = failureOf(it) })
                        update()
                        if (completed == addons.size) finished = true
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        stopSkeleton()
        cancelSearchTasks()
        cards.forEach { it.unload() }
        super.onDestroy()
    }

    private fun render(sections: Map<String, List<Meta>>, query: String, moveFocus: Boolean) {
        stopSkeleton()
        val selected = (currentFocus?.tag as? String)?.takeIf { resultsScroll.hasFocus() }
        val key = searchRenderKey(sections.mapValues { (_, list) -> list.map { "${it.type}:${it.id}:${it.poster}:${it.background}:${it.name}" } }, query)
        if (key == rendered) {
            if (selected == null && moveFocus) firstResult?.requestFocus()
            return
        }
        rendered = key
        val posters = mutableListOf<() -> Unit>()
        cards.forEach { it.unload() }
        cards.clear()
        firstRowCards = emptyList()
        firstResult = null
        resultsAction = null
        results.removeAllViews()
        val total = sections.values.sumOf { it.size }
        resultCount.text = if (total == 0 || query.isEmpty()) "" else plural(R.plurals.search_titles, total)
        var rowIndex = 0
        sections.forEach { (label, list) ->
            val currentRow = rowIndex++
            val rowCards = mutableListOf<MediaCardView>()
            val group = column(Gravity.START).apply { clipChildren = false }
            group.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(PAD), 0, dp(PAD), 0)
                addView(text(label, 15f, bold = true).onArt())
                addView(text(list.size.toString(), SMALL, color = TEXT_2).onArt(),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            val caption = text("", 13f, bold = false, color = TEXT).onArt().apply {
                visibility = View.INVISIBLE
                maxWidth = dp(380)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            val rail = HorizontalCardRail(
                screen = this,
                cardGapPx = dp(CARD_GAP_RAIL),
                paddingStartPx = dp(PAD),
                paddingTopPx = dp(9),
                paddingEndPx = dp(PAD),
                paddingBottomPx = dp(9),
                rightFadePx = dp(40),
                stopAtStart = true,
                cullLeft = true,
            ).apply {
                onScroll = {
                    rowCards.getOrNull(this.selected)?.takeIf { it.hasFocus() }?.let { card ->
                        caption.translationX = (card.left - scroller.scrollX).toFloat()
                            .coerceIn(dp(PAD).toFloat(), (scroller.width - dp(PAD) - caption.width).coerceAtLeast(dp(PAD)).toFloat())
                    }
                }
            }
            list.forEachIndexed { index, meta ->
                val c = card(meta, caption, rail, index, posters)
                rowCards += c
                rail.appendCard(c)
            }
            if (currentRow == 0) firstRowCards = rowCards
            group.addView(rail.scroller, LinearLayout.LayoutParams(-1, dp(SEARCH_POSTER_H + 18)))
            group.addView(caption, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            results.addView(group, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })
        }
        (posters.take(Images.THREADS) + posters.drop(Images.THREADS).asReversed()).forEach { it() }
        sections.values.firstOrNull()?.firstOrNull()?.let(::show)
        val target = if (selected != null) cards.firstOrNull { it.tag == selected } ?: firstResult else if (moveFocus) firstResult else null
        target?.post { target.requestFocus() }
    }

    private fun card(meta: Meta, caption: TextView, rail: HorizontalCardRail, index: Int, posters: MutableList<() -> Unit>): MediaCardView {
        val card = MediaCardView(
            screen = this,
            titleName = meta.name,
            posterUrl = meta.poster,
            artUrl = meta.background,
            widthPx = dp(SEARCH_POSTER_W),
            heightPx = dp(SEARCH_POSTER_H),
            fadeIn = false,
            retryOnFailure = true,
        ).apply {
            tag = "${meta.type}:${meta.id}"
            dim(true, animate = false)
            setOnFocusChanged { has ->
                dim(!has)
                if (has) {
                    (rail.scroller.parent as? View)?.let { group ->
                        resultsScroll.smoothScrollTo(0, group.top)
                    }
                    caption.text = meta.name + (meta.year?.let { "$DOT${it.take(4)}" } ?: "")
                    caption.visibility = View.VISIBLE
                    rail.scrollToCard(index)
                    caption.post { rail.onScroll?.invoke() }
                    show(meta)
                } else caption.visibility = View.INVISIBLE
            }
            setOnClickListener {
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) remember(query)
                startActivity(Intent(this@SearchActivity, DetailsActivity::class.java)
                    .putExtra("type", meta.type).putExtra("id", meta.id).putExtra("name", meta.name)
                    .putExtra("poster", meta.poster).putExtra("background", meta.background))
            }
        }
        cards += card
        if (firstResult == null) firstResult = card
        posters += { card.load() }
        return card
    }

    private fun show(meta: Meta) {
        if (focused?.type == meta.type && focused?.id == meta.id) return
        focused = meta
        hero.visibility = View.VISIBLE
        val url = meta.background ?: meta.poster
        if (url != null && url != art.tag) {
            art.animate().cancel()
            if (art.drawable != null) artBack.setImageDrawable(art.drawable)
            art.alpha = 0f
            Images.load(url, art, resources.displayMetrics.widthPixels, urgent = true, failed = {
                if (focused === meta) {
                    art.setImageDrawable(artBack.drawable)
                    art.alpha = 1f
                    refrost()
                }
            }) {
                if (focused === meta) {
                    art.enter(PAGE_MS).alpha(1f).withEndAction {
                        if (focused === meta) artBack.setImageDrawable(null)
                    }.start()
                    refrost()
                }
            }
        } else if (url == null) {
            resetBackdrop()
        }
        heroName.text = meta.name
        heroLogo.tag = null
        heroLogo.setImageDrawable(null)
        heroName.visibility = View.VISIBLE
        heroLogo.visibility = View.GONE
        Images.load(meta.logo ?: Images.logoFor(meta.id), heroLogo, dp(HERO_LOGO_W), urgent = true) {
            if (focused === meta) {
                val d = heroLogo.drawable
                if (d != null) {
                    val (w, h) = fitLogoBounds(d.intrinsicWidth, d.intrinsicHeight, dp(HERO_LOGO_W), dp(HERO_LOGO_H))
                    if (w > 0 && h > 0) {
                        heroLogo.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.BOTTOM or Gravity.START)
                    }
                }
                heroLogo.visibility = View.VISIBLE
                heroName.visibility = View.GONE
                val bmp = (d as? BitmapDrawable)?.bitmap
                if (bmp != null) {
                    background({
                        runCatching {
                            val copy = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: return@runCatching null
                            val pixels = IntArray(copy.width * copy.height)
                            copy.getPixels(pixels, 0, copy.width, 0, 0, copy.width, copy.height)
                            if (!needsDarkLogoLift(pixels)) {
                                copy.recycle()
                                return@runCatching null
                            }
                            for (i in pixels.indices) pixels[i] = liftDarkLogoPixel(pixels[i])
                            copy.setPixels(pixels, 0, copy.width, 0, 0, copy.width, copy.height)
                            copy
                        }.getOrNull()
                    }) { result ->
                        val lifted = result.getOrNull() ?: return@background
                        if (focused === meta) heroLogo.setImageBitmap(lifted)
                        else lifted.recycle()
                    }
                }
            }
        }
        val length = if (hasEpisodes(meta.type, meta.videos)) {
            meta.videos.map { it.season }.filter { it > 0 }.distinct().size.takeIf { it > 0 }?.let { plural(R.plurals.seasons, it) }
        } else meta.runtime?.let(::runtime)
        val factsText = listOfNotNull(meta.year, meta.genres.firstOrNull(), length).joinToString(DOT)
        val ratings = shownRatings(Settings.ratings(this), meta.rating, null)
        heroFacts.text = if (factsText.isNotEmpty() && ratings.isNotEmpty()) "$factsText$DOT" else factsText
        heroRatings.removeAllViews()
        addRatings(heroRatings, ratings, firstGap = 0)
        val description = meta.description.orEmpty()
        heroAbout.text = description
        heroAbout.visibility = if (meta.description.isNullOrBlank()) View.GONE else View.VISIBLE
        heroAbout.post {
            if (focused !== meta || heroAbout.text.toString() != description) return@post
            val layout = heroAbout.layout ?: return@post
            if (layout.lineCount >= 2 && layout.getEllipsisCount(1) > 0) {
                val end = layout.getLineStart(1) + layout.getEllipsisStart(1)
                heroAbout.text = synopsisAtSentence(description, end)
            }
        }
    }

    private data class CachedSearch(val sections: Map<String, List<Meta>>, val savedAtMs: Long)

    private companion object {
        const val RECENT = 6
        const val PER_TYPE = 24
        const val TYPING_PAUSE = 850L
        const val MIN_AUTO_SEARCH_LEN = 2
        const val SEARCH_CACHE_TTL_MS = 5 * 60_000L
        const val HEADER_H = 70
        const val HERO_TOP = 128
        const val HERO_LOGO_W = 340
        const val HERO_LOGO_H = 68
        const val RESULTS_TOP = 286
        const val SEARCH_POSTER_W = 92
        const val SEARCH_POSTER_H = 138
        const val VOICE_REQUEST = 101

        val searchCache = object : LinkedHashMap<String, CachedSearch>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearch>?): Boolean = size > 24
        }

        // Cached daemon pool so a slow add-on stuck in readTimeout on a previous search never queues a new search.
        val searchPool = Executors.newCachedThreadPool { r ->
            Thread(r, "miraya-search").apply { isDaemon = true }
        }
    }
}
