// Synthetic scanner-only examples. This file is outside the Android source tree and never compiled.
import java.net.URL
import android.app.PendingIntent
import android.content.Context
import android.util.Log

fun badExamples(error: Exception) {
    Runtime.getRuntime().exec("placeholder")
    val danger = PendingIntent.FLAG_MUTABLE
    val shared = Context.MODE_WORLD_READABLE
    Log.e("Example", "Example", error)
}
