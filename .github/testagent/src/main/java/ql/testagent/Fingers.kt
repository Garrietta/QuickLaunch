package ql.testagent

import android.hardware.input.InputManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.system.exitProcess

/**
 * Touches and keys with exact pauses in between, which one command after the other can't do. Only for the shell, which
 * may do this: CLASSPATH=<the path of this app> app_process / ql.testagent.Fingers at:81200 tap:400,1600 60 key:4
 *
 * tap:x,y is a finger that stays down for 70 ms, key:n a key, a number a pause in ms, at:t waits for that uptime.
 */
object Fingers {
    private val from: Class<*> = try {
        Class.forName("android.hardware.input.InputManagerGlobal")
    } catch (e: ClassNotFoundException) { // before Android 14
        InputManager::class.java
    }
    private val manager = from.getMethod("getInstance").invoke(null)
    private val inject = from.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)

    @JvmStatic
    fun main(args: Array<String>) {
        for (a in args) {
            val value = a.substringAfter(':')
            when (a.substringBefore(':')) {
                "tap" -> value.split(',').let { (x, y) -> tap(x.toFloat(), y.toFloat()) }
                "key" -> key(value.toInt())
                "poke" -> value.split(',').let { (x, y) ->
                    val down = SystemClock.uptimeMillis()
                    Log.i("QLAGENT", "POKE")
                    touch(MotionEvent.ACTION_DOWN, down, x.toFloat(), y.toFloat())
                    SystemClock.sleep(4)
                    touch(MotionEvent.ACTION_CANCEL, down, x.toFloat(), y.toFloat())
                }
                "at" -> SystemClock.sleep(maxOf(0, value.toLong() - SystemClock.uptimeMillis()))
                else -> SystemClock.sleep(a.toLong())
            }
        }
        exitProcess(0)
    }

    private fun send(e: InputEvent) {
        inject.invoke(manager, e, 0)
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        Log.i("QLAGENT", "FINGER DOWN")
        touch(MotionEvent.ACTION_DOWN, down, x, y)
        SystemClock.sleep(70)
        Log.i("QLAGENT", "FINGER UP")
        touch(MotionEvent.ACTION_UP, down, x, y)
    }

    private fun touch(action: Int, down: Long, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, if (action == MotionEvent.ACTION_UP) 0f else 1f, 1f, 0, 1f, 1f, 0, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        send(e)
    }

    private fun key(code: Int) {
        val now = SystemClock.uptimeMillis()
        Log.i("QLAGENT", "KEY $code")
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            send(KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
        }
    }
}
