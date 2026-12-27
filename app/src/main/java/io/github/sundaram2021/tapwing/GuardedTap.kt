package io.github.sundaram2021.tapwing

import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo as Node
import io.github.sundaram2021.tapwing.core.*
import java.security.MessageDigest

internal fun Node.isPrivateControl(): Boolean {
    if (isPassword || Build.VERSION.SDK_INT >= 34 && isAccessibilityDataSensitive) return true
    val field = inputType
    val variation = field and InputType.TYPE_MASK_VARIATION
    when (field and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true
        InputType.TYPE_CLASS_TEXT -> if (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return true
    }
    if (!isVisibleToUser) return false
    val title = if (isEditable) hintText ?: contentDescription else contentDescription ?: text
    return AppAccess.protectedField(title?.toString().orEmpty(),viewIdResourceName)
}

/** A single short-lived approval. No screen contents, hashes or handles are persisted. */
internal data class GuardedTap(
    val app: String, val window: Int, val target: Control, val node: Node,
    val snapshot: List<Byte>, val until: Long
) {
    fun valid(label: String) = SystemClock.elapsedRealtime() < until &&
        label.equals(target.name,true) && (label in ScreenRoute.consequential || node.isCheckable)

    companion object {
        fun fingerprint(nodes: List<Node>): List<Byte> {
            val digest = MessageDigest.getInstance("SHA-256")
            fun add(value: Any?) {
                val text = value?.toString().orEmpty()
                digest.update((text.length.toString()+":").toByteArray())
                digest.update(text.toByteArray())
            }
            val bounds = android.graphics.Rect()
            for (item in nodes) {
                item.getBoundsInScreen(bounds)
                add(bounds)
                add(item.viewIdResourceName)
                add(item.className)
                add(item.text)
                add(item.contentDescription)
                add(item.isCheckable)
                add(item.isChecked)
                add(item.isSelected)
                add(item.isFocused)
            }
            return digest.digest().toList()
        }
    }
}
