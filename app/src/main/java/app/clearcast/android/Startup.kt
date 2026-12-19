package app.clearcast.android

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * How long each step of opening the app takes, as one line in the system log (`adb logcat -s Clearcast`), so the
 * first page stays quick on the Kompakt. Times are milliseconds since Android started the app's process.
 */
object Startup {
    private val marks = StringBuilder()
    private var logged = false

    @Synchronized fun mark(step: String) {
        if (logged) return
        marks.append(step).append(' ').append(SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()).append(", ")
    }

    /** A detail, such as the library's size. */
    @Synchronized fun note(text: String) { if (!logged) marks.append(text).append(", ") }

    /** Once the first page is on screen. */
    @Synchronized fun done() {
        if (logged) return
        mark("first frame")
        logged = true
        Log.i("Clearcast", "Start-up: " + marks.removeSuffix(", "))
    }
}
