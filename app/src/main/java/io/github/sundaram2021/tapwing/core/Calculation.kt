package io.github.sundaram2021.tapwing.core

import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** The model may select a supported task, never supply or change its arguments. */
@ConsistentCopyVisibility
data class Calculation private constructor(val expression: String, val answer: String) {
    companion object {
        private val words = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty".split(" ")
        private val operators = mapOf("times" to "*", "multiplied by" to "*", "x" to "*", "×" to "*",
            "plus" to "+", "minus" to "-", "−" to "-", "divided by" to "/", "÷" to "/")
        private val pattern = Regex("""(?:(?:please |can you |could you )?(?:calculate |what is |what's |work out |compute |show me |tell me |how much is )?)?([a-z]+|0|[1-9][0-9]{0,2}) *(times|multiplied by|divided by|plus|minus|[x×÷*/+−-]) *(0|[1-9][0-9]{0,2}|[a-z]+)(?: (?:in calculator|in the calculator|please))?[.?!]?""")
        private val product = Regex("""(?:can you |could you |please )?(?:find |give me |what is |what's |show me |tell me )?the product of ([a-z]+|0|[1-9][0-9]{0,2}) and ([a-z]+|0|[1-9][0-9]{0,2})[.?!]?""")

        private fun number(value: String) = value.toIntOrNull() ?: words.indexOf(value).takeIf { it >= 0 }

        private val localPrefix = Regex("""^locally[,:]? +""", RegexOption.IGNORE_CASE)

        const val LOCAL_HINT = "After locally, give both numbers and one operation."

        fun localReply(request: String): String? {
            val text = request.trim()
            val prefix = localPrefix.find(text) ?: return null
            val task = parse(text.substring(prefix.value.length))
                ?: return LOCAL_HINT
            return "Local answer: ${task.answer}. Not verified in Calculator."
        }

        fun parse(request: String): Calculation? {
            if (request.length !in 3..120) return null
            val text = request.trim().lowercase()
            val match = pattern.matchEntire(text) ?: product.matchEntire(text) ?: return null
            val left = number(match.groupValues[1]) ?: return null
            val right = number(match.groupValues.last()) ?: return null
            val op = if (match.groupValues.size == 3) "*" else operators[match.groupValues[2]] ?: match.groupValues[2]
            val result = when (op) {
                "+" -> left + right
                "-" -> left - right
                "*" -> left * right
                "/" -> if (right != 0 && left % right == 0) left / right else return null
                else -> return null
            }
            return Calculation("$left$op$right", result.toString())
        }
    }

    fun authorized(reply: String) = reply == "CALCULATE $expression"
}

data class Display(val window: Int, val formula: String, val result: String?)

internal class CalculatorFailure(val hint: String) : Exception(hint) {
    companion object {
        const val RECOVERY = "If available, use Switch Access or Voice Access to finish the draft or select Delete until blank. " +
            "Then ask again. For a local answer, say locally followed by the calculation."
        const val POSSIBLE_INPUT = "Keys may have been entered. No verified result. $RECOVERY"
        const val DRAFT = "Nothing entered. Calculator has unfinished input. $RECOVERY"
        const val LAYOUT = "Nothing entered. Can’t verify all required keys. Check the Calculator keypad."
        const val MISSING = "Nothing entered. No supported system Calculator found. Check that a built-in Google or Android Calculator is enabled."
        const val AMBIGUOUS = "Nothing entered. Two supported system Calculators found. Tapwing needs exactly one enabled."
        const val UNAVAILABLE = "Nothing entered. Couldn’t verify Calculator. Check the app and accessibility access."
    }
}

internal fun <T> chooseCalculator(eligible: List<T>): T = when (eligible.size) {
    0 -> throw CalculatorFailure(CalculatorFailure.MISSING)
    1 -> eligible.single()
    else -> throw CalculatorFailure(CalculatorFailure.AMBIGUOUS)
}

interface Keypad {
    val attempted: Boolean
    suspend fun supports(expected: Display, keys: Set<Char>): Boolean
    suspend fun display(): Display?
    suspend fun press(expected: Display, key: Char): Boolean
}

/** Stop and click compete for the same one-shot permit. Never hold a lock across Binder. */
internal class ClickPermit {
    class Token { val claimed = Any() }
    private val pending = java.util.concurrent.atomic.AtomicReference<Any?>()
    fun prepare() = Token().also { pending.set(it) }
    fun revoke() = pending.set(null)
    fun claim(token: Token) = pending.compareAndSet(token, token.claimed)
    // Revocable through preparation, not once committed to the platform call.
    fun commit(token: Token) = pending.compareAndSet(token.claimed, null)
}

/** No suspension or dispatcher hop between the last checks and the platform action. */
internal inline fun <T : Any> dispatchKey(
    expected: Display,
    resolve: () -> T?,
    display: () -> Display?,
    authorized: () -> Boolean,
    click: (T) -> Boolean
): Boolean {
    val button = resolve() ?: return false
    return display() == expected && authorized() && click(button)
}

/** Never repeat a click, even if Android loses its acknowledgement. */
suspend fun Calculation.enter(pad: Keypad, allowed: () -> Boolean): String = try {
    enterVerified(pad, allowed)
} catch (failure: CalculatorFailure) {
    throw failure
} catch (failure: Exception) {
    currentCoroutineContext().ensureActive()
    if (failure is CancellationException && failure !is TimeoutCancellationException) throw failure
    throw CalculatorFailure(when {
        pad.attempted -> CalculatorFailure.POSSIBLE_INPUT
        failure is TimeoutCancellationException -> "Nothing entered. Calculator timed out. Check that its display is visible."
        else -> CalculatorFailure.UNAVAILABLE
    })
}

private suspend fun Calculation.enterVerified(pad: Keypad, allowed: () -> Boolean): String {
    suspend fun await(ready: (Display) -> Boolean): Display {
        while (true) {
            delay(40)
            check(allowed())
            val value = pad.display()
            if (value != null && ready(value)) return value
        }
    }
    // Cold launch has its own budget. Never extend the deadline once key entry begins.
    var current = withTimeout(10_000) { await { true } }
    return withTimeout(6_000) {
        val window = current.window
        val grouped = NumberFormat.getIntegerInstance().format(answer.toInt()).replace("\u202f", "").replace(" ", "").replace("−", "-")
        check(allowed())
        if (current.formula.isNotEmpty() && current.result == null) throw CalculatorFailure(CalculatorFailure.DRAFT)
        if (!pad.supports(current, (expression + "=").toSet())) throw CalculatorFailure(CalculatorFailure.LAYOUT)
        for ((index, key) in (expression + "=").withIndex()) {
            check(allowed() && pad.press(current, key))
            current = await {
                check(it.window == window)
                if (key == '=') (it.result == answer || it.result == grouped) &&
                    (it.formula.isEmpty() || it.formula == expression || it.formula == it.result)
                else it.formula == expression.take(index + 1) && it.result == null
            }
        }
        check(allowed())
        checkNotNull(current.result)
    }
}
