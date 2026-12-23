package io.github.sundaram2021.tapwing

import android.app.Activity
import android.content.Intent
import java.util.concurrent.CountDownLatch

/** A debug-only stand-in for an editor. It cannot be launched by other apps. */
class SelectionProbeActivity : Activity() {
    val returned = CountDownLatch(1)
    var replacement: String? = null
        private set

    fun sendSelection() {
        startActivityForResult(Intent(this,SelectionActivity::class.java)
            .setAction(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT,"open   Camera")
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,false), 1)
    }

    @Deprecated("Framework activity callback")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code,result,data)
        if (code != 1) return
        if (result == RESULT_OK) replacement = data?.getStringExtra(Intent.EXTRA_PROCESS_TEXT)
        returned.countDown()
    }
}
