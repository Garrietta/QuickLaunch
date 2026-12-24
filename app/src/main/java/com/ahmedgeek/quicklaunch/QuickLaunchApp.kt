package com.ahmedgeek.quicklaunch

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import com.ahmedgeek.quicklaunch.actions.ActionRunner
import com.ahmedgeek.quicklaunch.actions.Assistants
import com.ahmedgeek.quicklaunch.actions.ContactsIndex
import com.ahmedgeek.quicklaunch.actions.DeviceActions
import com.ahmedgeek.quicklaunch.assist.ScreenContext
import com.ahmedgeek.quicklaunch.clipboard.ClipboardLinkSource
import com.ahmedgeek.quicklaunch.index.AppIndex
import com.ahmedgeek.quicklaunch.launch.AppLauncher
import com.ahmedgeek.quicklaunch.launch.HomeShortcuts
import com.ahmedgeek.quicklaunch.launch.Shortcuts
import com.ahmedgeek.quicklaunch.notify.NotificationStore
import com.ahmedgeek.quicklaunch.overlay.OverlayController
import com.ahmedgeek.quicklaunch.results.Composer
import com.ahmedgeek.quicklaunch.search.PickStore
import com.ahmedgeek.quicklaunch.settings.Prefs
import com.ahmedgeek.quicklaunch.ui.IconLoader
import com.ahmedgeek.quicklaunch.ui.KeyboardUtil
import com.ahmedgeek.quicklaunch.web.Browser
import com.ahmedgeek.quicklaunch.web.Rates
import com.ahmedgeek.quicklaunch.web.SearchHistory
import com.ahmedgeek.quicklaunch.web.SuggestClient
import com.ahmedgeek.quicklaunch.web.Trends

/**
 * Everything that outlives a showing of the panel, which is rebuilt every time it opens: the app index,
 * caches, stores and the parts that talk to the system.
 */
class QuickLaunchApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var index: AppIndex
        private set
    lateinit var shortcuts: Shortcuts
        private set
    lateinit var icons: IconLoader
        private set
    lateinit var launcher: AppLauncher
        private set
    lateinit var homeShortcuts: HomeShortcuts
        private set
    lateinit var overlay: OverlayController
        private set
    lateinit var clipboardLinks: ClipboardLinkSource
        private set
    lateinit var history: SearchHistory
        private set
    lateinit var picks: PickStore
        private set
    lateinit var suggest: SuggestClient
        private set
    lateinit var trends: Trends
        private set
    lateinit var rates: Rates
        private set
    lateinit var notifications: NotificationStore
        private set
    lateinit var contacts: ContactsIndex
        private set
    lateinit var assistants: Assistants
        private set
    lateinit var runner: ActionRunner
        private set
    lateinit var device: DeviceActions
        private set
    lateinit var screen: ScreenContext
        private set
    lateinit var composer: Composer
        private set

    /** Main thread: something the open panel shows has changed. Null while no panel is open. */
    var refresh: (() -> Unit)? = null

    override fun onCreate() {
        val t0 = SystemClock.elapsedRealtimeNanos()
        super.onCreate()
        prefs = Prefs(this)
        index = AppIndex(this)
        shortcuts = Shortcuts(this, index)
        icons = IconLoader(this, index, shortcuts)
        launcher = AppLauncher(this, index)
        homeShortcuts = HomeShortcuts(this, index)
        overlay = OverlayController(this)
        clipboardLinks = ClipboardLinkSource(this)
        history = SearchHistory(filesDir)
        picks = PickStore(filesDir)
        suggest = SuggestClient(prefs)
        trends = Trends(cacheDir, prefs)
        rates = Rates(cacheDir)
        notifications = NotificationStore(this)
        contacts = ContactsIndex(this)
        assistants = Assistants(this, index, prefs)
        runner = ActionRunner(this, prefs)
        device = DeviceActions(this)
        screen = ScreenContext(this)
        composer = Composer(this)
        KeyboardUtil.touchOnly = testInt("test_touch", 0) != 0
        KeyboardUtil.reportedFirst = testInt("test_ime", 0)

        // Runs while the panel is being built; it waits a few ms for the apps at most.
        Bg.bg.post {
            index.loadCache()
            history.load()
            picks.load()
        }

        getSystemService(LauncherApps::class.java).registerCallback(packageCallback, Bg.bg)

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "app.onCreate took ${(SystemClock.elapsedRealtimeNanos() - t0) / 1000} us")
        }
    }

    /** Switches for the emulator check, set in its settings file. Debug builds only. */
    fun testInt(key: String, otherwise: Int): Int =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) otherwise else prefs.sp.getInt(key, otherwise)

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packageNames.forEach(::changed)
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packageNames.forEach(::changed)
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) =
            packageNames.forEach(::changed)
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) =
            packageNames.forEach(::changed)

        private fun changed(packageName: String) {
            icons.invalidatePackage(packageName)
            Browser.invalidate()
            Bg.main.post {
                runner.forgetPackage(packageName)
                shortcuts.expire()
            }
            index.revalidate(force = true)
            Bg.main.post { assistants.refresh(force = true) { refresh?.invoke() } }
        }
    }

    companion object {
        const val TAG = "QL"
        fun get(context: Context): QuickLaunchApp = context.applicationContext as QuickLaunchApp
    }
}
