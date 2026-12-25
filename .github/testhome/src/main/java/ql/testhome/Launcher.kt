package ql.testhome

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs

private fun say(s: String) = Log.i("QLHOME", s)

private fun pill(color: Int) = GradientDrawable().apply { cornerRadius = 1000f; setColor(color) }

/**
 * Places are those of One UI 9 on a folded Galaxy Z Fold 8 (1248 x 1972), or all of it smaller by "scale", for an
 * emulator that is to be as quick as a phone. Everything it is asked to do is written to the log. How One UI makes its search boxes isn't known, so there are several ways, chosen by "style".
 *
 * Google's box and Finder's button next to each other: plain (a name in the code nobody could know), ids (named as
 * in One UI 8.5), row (in a line together, and Google's says nothing about itself), drawn (one view that draws
 * both, as Compose would), behind (plain, and the Home screen stays as it is behind the open app list).
 *
 * Finder's bar across the screen, with a microphone: bar (which reacts as a whole, except for the microphone), split (the
 * part before the microphone reacts, not the whole), drawnbar (one view that draws it).
 */
class Launcher : Activity() {
    private lateinit var root: Pages
    private lateinit var home: FrameLayout
    private var drawer: View? = null
    private var finder: View? = null
    private var page = 0
    private var style = "plain"
    private var busyUntil = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        root = Pages(this)
        root.pivotX = 0f
        root.pivotY = 0f
        setContentView(FrameLayout(this).apply { addView(root, FrameLayout.LayoutParams(1248, 1972)) })
        scale(intent)
        build(intent.getStringExtra("style") ?: "plain")
    }

    private fun scale(intent: Intent) {
        scale = intent.getFloatExtra("scale", scale)
        root.scaleX = scale
        root.scaleY = scale
    }

    /** Home was pressed, or a test wants another kind of button. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (SystemClock.uptimeMillis() < busyUntil) { // One UI Home does the same
            say("HOME IGNORED")
            return
        }
        closeFinder()
        closeDrawer()
        scale(intent)
        intent.getStringExtra("style")?.let { build(it) }
    }

    private companion object {
        var scale = 1f
    }

    private fun build(style: String) {
        say("HOME $style")
        this.style = style
        root.removeAllViews()
        home = FrameLayout(this)
        root.addView(home)
        for (i in 0 until 12) put(home, icon("App $i"), 100 + (i % 4) * 270, 640 + (i / 4) * 290, 230, 260)
        for (i in 0 until 4) put(home, icon("Dock $i"), 100 + i * 270, 1700, 230, 200)
        when (style) {
            "drawn", "drawnbar" -> return put(home, DrawnBar(this, alone = style == "drawnbar", { tapFinder() }, { tapMicrophone() }), 104, 1537, 1040, 130)
            "bar", "split" -> return put(home, wideBar(split = style == "split"), 104, 1537, 1040, 130)
            "row" -> return put(home, row(), 104, 1537, 1040, 130)
        }
        val google = LinearLayout(this)
        google.background = pill(0x66333333)
        google.gravity = Gravity.CENTER_VERTICAL
        google.contentDescription = "Google Search"
        google.setOnClickListener { say("GOOGLE") }
        put(home, google, 104, 1537, 694, 130)
        put(home, button(if (style == "ids") R.id.finderContainer else R.id.some_pill), 844, 1537, 299, 130)
    }

    private fun button(name: Int) = LinearLayout(this).apply {
        id = name
        background = pill(0x66333333)
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(picture(null), LinearLayout.LayoutParams(60, 60))
        addView(word())
        setOnClickListener { tapFinder() }
    }

    private fun word() = TextView(this).apply {
        setText(R.string.finder_on_indicator)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f) // all sizes here are those of the phone, whatever the emulator's
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun picture(what: String?) = ImageView(this).apply {
        setImageResource(android.R.drawable.ic_menu_search)
        contentDescription = what
    }

    private fun row() = LinearLayout(this).apply {
        val google = LinearLayout(context)
        google.background = pill(0x66333333)
        google.gravity = Gravity.CENTER_VERTICAL
        google.setOnClickListener { say("GOOGLE") }
        google.addView(picture("Google"), LinearLayout.LayoutParams(80, 80))
        google.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        google.addView(picture("Voice search").apply { setOnClickListener { say("GOOGLE MIC") } }, LinearLayout.LayoutParams(110, 110))
        addView(google, LinearLayout.LayoutParams(694, 130))
        addView(button(R.id.some_pill), LinearLayout.LayoutParams(299, 130).apply { leftMargin = 46 })
    }

    private fun wideBar(split: Boolean) = LinearLayout(this).apply {
        background = pill(0x66333333)
        gravity = Gravity.CENTER_VERTICAL
        val front = LinearLayout(context)
        front.gravity = Gravity.CENTER_VERTICAL
        front.addView(picture("Search"), LinearLayout.LayoutParams(120, 80))
        front.addView(word())
        addView(front, LinearLayout.LayoutParams(0, 130, 1f))
        (if (split) front else this).setOnClickListener { tapFinder() }
        val mic = FrameLayout(context)
        mic.addView(picture("Voice search"), FrameLayout.LayoutParams(80, 80, Gravity.CENTER))
        mic.setOnClickListener { tapMicrophone() }
        addView(mic, LinearLayout.LayoutParams(130, 130).apply { rightMargin = 20 })
    }

    private fun put(parent: FrameLayout, v: View, x: Int, y: Int, w: Int, h: Int) =
        parent.addView(v, FrameLayout.LayoutParams(w, h).apply { leftMargin = x; topMargin = y })

    private fun icon(name: String) = TextView(this).apply {
        text = name
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f)
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setTextColor(-1)
        background = GradientDrawable().apply { cornerRadius = 60f; setColor(0x442288FF) }
        setOnClickListener { say("ICON $name") }
    }

    // One UI Home fades over to its Finder screen at once, and that asks for the keyboard a moment later.
    private fun tapFinder() {
        say("FINDER TAPPED")
        root.post { openFinder() }
    }

    private fun tapMicrophone() {
        say("MIC")
        root.post { openFinder() }
    }

    private fun openFinder() {
        if (finder != null) return
        say("FINDER OPENED")
        busyUntil = SystemClock.uptimeMillis() + 150
        val f = FrameLayout(this)
        f.setBackgroundColor(0xEE101018.toInt())
        f.isClickable = true
        val box = EditText(this).apply { hint = "Search"; setTextColor(-1); setHintTextColor(0x88FFFFFF.toInt()) }
        put(f, box, 80, 900, 1088, 140)
        f.alpha = 0f
        root.addView(f)
        f.animate().alpha(1f).setDuration(100).start()
        home.animate().alpha(0f).setDuration(50).start()
        finder = f
        box.postDelayed({
            if (finder === f) {
                box.requestFocus()
                getSystemService(InputMethodManager::class.java).showSoftInput(box, 0)
            }
        }, 130)
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) say("HOME GOT IT")
        return super.dispatchTouchEvent(e)
    }

    private fun closeFinder(): Boolean {
        val f = finder ?: return false
        say("FINDER CLOSED")
        finder = null
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        f.animate().alpha(0f).setDuration(100).withEndAction { root.removeView(f) }.start()
        if (drawer == null) home.animate().alpha(1f).setDuration(100).start()
        return true
    }

    fun openDrawer() {
        if (drawer != null || finder != null) return
        say("DRAWER OPENED")
        val d = FrameLayout(this)
        d.setBackgroundColor(0xCC101018.toInt())
        d.isClickable = true
        for (i in 0 until 20) put(d, icon("Drawer $i"), 100 + (i % 4) * 270, 300 + (i / 4) * 290, 230, 250) // number 19 is where the button was
        val search = TextView(this).apply { text = "Search"; gravity = Gravity.CENTER; setTextColor(-1); background = pill(0x88333333.toInt()) }
        search.setOnClickListener { say("DRAWER SEARCH"); root.post { openFinder() } }
        put(d, search, 104, 1760, 1040, 130)
        d.translationY = 400f
        d.alpha = 0f
        root.addView(d)
        d.animate().alpha(1f).translationY(0f).setDuration(300).start()
        if (style != "behind") home.animate().alpha(0f).setDuration(200).start()
        drawer = d
    }

    private fun closeDrawer(): Boolean {
        val d = drawer ?: return false
        say("DRAWER CLOSED")
        drawer = null
        root.removeView(d)
        home.animate().alpha(1f).setDuration(200).start()
        return true
    }

    fun turnPage(by: Int) {
        page += by
        say("PAGE $page")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!closeFinder() && !closeDrawer()) say("BACK ON HOME")
    }

    /** Swipes: up for the app list, sideways for the next page. */
    private class Pages(private val launcher: Launcher) : FrameLayout(launcher) {
        private var x = 0f
        private var y = 0f
        private var done = false

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y; done = false }
                MotionEvent.ACTION_MOVE -> return abs(e.x - x) > 60 || abs(e.y - y) > 60
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { x = e.x; y = e.y; done = false }
            if (e.actionMasked == MotionEvent.ACTION_MOVE && !done) {
                val dx = e.x - x
                val dy = e.y - y
                if (dy < -150 && abs(dy) > abs(dx)) { done = true; launcher.openDrawer() }
                else if (abs(dx) > 150) { done = true; launcher.turnPage(if (dx < 0) 1 else -1) }
            }
            return true
        }
    }

    /**
     * Google's box and Finder's, or Finder's [alone] with its microphone, in one view that draws itself. All an
     * accessibility service can go by is what it says about itself.
     */
    private class DrawnBar(context: Context, private val alone: Boolean, private val onFinder: () -> Unit, private val onMicrophone: () -> Unit) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val finder = if (alone) Rect(0, 0, 1039, 130) else Rect(740, 0, 1039, 130)
        private val other = if (alone) Rect(890, 0, 1020, 130) else Rect(0, 0, 694, 130)

        override fun onDraw(c: Canvas) {
            paint.color = 0x66333333
            for (r in arrayOf(other, finder)) c.drawRoundRect(r.left.toFloat(), 0f, r.right.toFloat(), 130f, 65f, 65f, paint)
            paint.color = -1
            paint.textSize = 40f
            c.drawText("Finder", finder.left + 90f, 80f, paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) when {
                !other.contains(e.x.toInt(), e.y.toInt()) -> onFinder()
                alone -> onMicrophone()
                else -> say("GOOGLE")
            }
            return true
        }

        override fun getAccessibilityNodeProvider() = object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo {
                @Suppress("DEPRECATION")
                val n = if (id == HOST_VIEW_ID) AccessibilityNodeInfo.obtain(this@DrawnBar) else AccessibilityNodeInfo.obtain(this@DrawnBar, id)
                if (id == HOST_VIEW_ID) {
                    onInitializeAccessibilityNodeInfo(n)
                    n.addChild(this@DrawnBar, 1)
                    n.addChild(this@DrawnBar, 2)
                    return n
                }
                val r = Rect(if (id == 1) other else finder)
                val at = IntArray(2).also { getLocationOnScreen(it) }
                r.set((r.left * scale).toInt(), (r.top * scale).toInt(), (r.right * scale).toInt(), (r.bottom * scale).toInt())
                r.offset(at[0], at[1])
                n.setBoundsInScreen(r)
                n.setParent(this@DrawnBar)
                n.packageName = context.packageName
                n.className = "android.view.View"
                if (id == 2) n.text = "Finder" else if (alone) n.contentDescription = "Voice search" else n.text = "Google"
                n.isClickable = true
                n.isEnabled = true
                n.isVisibleToUser = isShown && (parent as View).alpha > 0f
                n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                return n
            }

            override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
                if (id != 2 || action != AccessibilityNodeInfo.ACTION_CLICK) return false
                onFinder()
                return true
            }
        }
    }
}

/** A row called Finder that is a switch, right where the button is on the Home screen. */
class HomeSettings : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val root = FrameLayout(this)
        root.setBackgroundColor(-1)
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(TextView(this).apply { text = "Finder"; textSize = 18f }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Switch(this).apply { isClickable = false })
        row.setOnClickListener { say("SWITCH") }
        root.addView(row, FrameLayout.LayoutParams(600, 130).apply { leftMargin = 600; topMargin = 1537 })
        setContentView(root)
    }
}
