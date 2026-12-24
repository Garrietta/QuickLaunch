package ql.testagent

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Shared text goes into the message box, as real chat apps do; Send moves it into the chat. */
class ChatActivity : Activity() {
    private lateinit var box: EditText
    private lateinit var chat: TextView
    private lateinit var picture: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(40, 160, 40, 80)
        chat = TextView(this).apply { textSize = 20f; text = "Muse (test)" }
        picture = ImageView(this)
        root.addView(chat)
        root.addView(picture, LinearLayout.LayoutParams(400, 640))
        val line = LinearLayout(this)
        line.gravity = Gravity.CENTER_VERTICAL
        box = EditText(this).apply { hint = "Message Muse" }
        val send = Button(this).apply { text = "↑"; contentDescription = "Send message" }
        send.setOnClickListener {
            chat.append("\nSENT: ${box.text}")
            Log.i("QLAGENT", "SENT: ${box.text}")
            box.setText("")
        }
        line.addView(box, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(send)
        root.addView(line)
        setContentView(root)
        take(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP) Log.i("QLAGENT", "TOUCH ${e.rawX.toInt()},${e.rawY.toInt()}")
        return super.dispatchTouchEvent(e)
    }

    private fun take(i: Intent) {
        Log.i("QLAGENT", "opened with ${i.action} type=${i.type}")
        i.getStringExtra(Intent.EXTRA_TEXT)?.let { box.setText(it) }
        @Suppress("DEPRECATION")
        val uri = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
        try {
            val b = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            picture.setImageBitmap(b)
            Log.i("QLAGENT", "PICTURE: ${b.width}x${b.height}")
        } catch (e: Exception) {
            Log.i("QLAGENT", "PICTURE FAILED: $e")
        }
    }
}

/** Speech recognition that always hears the same. */
class SpeechActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("QLAGENT", "LISTENING ${intent.action}")
        setContentView(TextView(this).apply { text = "Speak now"; textSize = 24f; setPadding(80, 80, 80, 80) })
        window.decorView.postDelayed({
            setResult(RESULT_OK, Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, arrayListOf("youtube")))
            finish()
        }, 900)
    }
}

/** Posts a message notification that can be answered, and writes down the answer. */
class AgentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val answer = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("reply")
        val nm = context.getSystemService(NotificationManager::class.java)
        if (answer != null) {
            Log.i("QLAGENT", "REPLY: $answer")
            nm.cancel(1)
            return
        }
        if (intent.action == "ql.testagent.WALLPAPER") {
            android.app.WallpaperManager.getInstance(context).setBitmap(scene())
            return
        }
        if (intent.action == "ql.testagent.CLIP") {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Copied", intent.getStringExtra("text")))
            return
        }
        if (intent.action == "ql.testagent.COUNTDOWN") {
            val wm = context.applicationContext.getSystemService(WindowManager::class.java)
            val v = View(context.applicationContext).apply {
                setBackgroundColor(0x60000000)
                setOnClickListener { Log.i("QLAGENT", "COUNTDOWN TOUCHED") }
            }
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
            )
            wm.addView(v, p)
            Log.i("QLAGENT", "COUNTDOWN")
            Handler(Looper.getMainLooper()).postAtTime({
                wm.removeViewImmediate(v)
                // And then the recorder's small button at the top, which announces itself.
                val button = View(context.applicationContext).apply { setBackgroundColor(0xFFCC2020.toInt()) }
                p.width = 160
                p.height = 60
                p.gravity = Gravity.TOP or Gravity.START
                wm.addView(button, p)
                button.post { button.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) }
                button.postDelayed({ wm.removeViewImmediate(button) }, 3000)
                Log.i("QLAGENT", "COUNTDOWN GONE")
            }, intent.getLongExtra("until", 0))
            return
        }
        if (intent.action == "read") {
            Log.i("QLAGENT", "READ")
            nm.cancel(1)
            return
        }
        nm.createNotificationChannel(NotificationChannel("chat", "Chat", NotificationManager.IMPORTANCE_HIGH))
        val self = Intent(context, AgentReceiver::class.java)
        val reply = PendingIntent.getBroadcast(context, 1, self, PendingIntent.FLAG_MUTABLE)
        val read = PendingIntent.getBroadcast(context, 2, Intent(self).setAction("read"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(context, "chat")
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("Muse")
            .setContentText("Your report is ready. Want a summary?")
            .setContentIntent(PendingIntent.getActivity(context, 3, Intent(context, ChatActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Reply", reply).addRemoteInput(RemoteInput.Builder("reply").setLabel("Reply").build()).build())
            .addAction(Notification.Action.Builder(null, "Mark as read", read).build())
            .build()
        nm.notify(1, n)
    }

    /** A colorful landscape, so see-through things have something to show. */
    private fun scene(): Bitmap {
        val b = Bitmap.createBitmap(1400, 2200, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 1300f, intArrayOf(0xFF27348B.toInt(), 0xFF2FA39A.toInt(), 0xFFF2B36B.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1400f, 2200f, p)
        p.shader = null
        p.color = 0xFFFFE9B0.toInt()
        c.drawCircle(980f, 520f, 150f, p)
        val colors = intArrayOf(0xFF7A4B8C.toInt(), 0xFFB5533C.toInt(), 0xFF3F2A3D.toInt())
        for ((i, color) in colors.withIndex()) {
            p.color = color
            val path = Path()
            val base = 900f + i * 330f
            path.moveTo(0f, 2200f)
            path.lineTo(0f, base)
            for (x in 0..14) path.lineTo(x * 100f, base + (if ((x + i) % 2 == 0) -120f else 90f) * (1f - i * 0.2f))
            path.lineTo(1400f, 2200f)
            path.close()
            c.drawPath(path, p)
        }
        return b
    }
}
