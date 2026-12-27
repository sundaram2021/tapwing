package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** Access is checked at observation and again at dispatch. Never migrate an allowlist to broad consent. */
internal object AppAccess {
    private val system = Regex("""(?:^|\.)(?:settings|systemui|permissioncontroller|packageinstaller|keychain|incallui|dialer|inputmethod|installer|documentsui|credentialmanager|managedprovisioning|keyguard|securitycenter)(?:\.|$)""")
    private val privateApp = Regex("""bank|authenticator|authy|bitwarden|lastpass|1password|password|keepass|protonpass|passkey|vault|wallet|private ?space|secure ?folder|safe ?folder|payments?|google ?pay|paisa\.user|gpay|phonepe|paytm|bhim|one97|tez\b|paypal|cred\.club|yono|zerodha|groww|(?:^|[. ])(?:upi|imobile|sbi|hdfc|icici|kotak|axis|cred|mfa|otp|2fa)(?:$|[. ])|बैंक|भुगतान""")
    private val confidential = Regex("""\b(?:password|passcode|pin|otp|cvv|cvc|passkey|recovery phrase|backup codes?|two[- ]factor|one[- ]time (?:code|password)|verification code|card number|security code|unlock|private (?:folder|space|files?)|secure (?:folder|files?)|locked folder|safe folder|enter code|sign in|log in|authenticate)\b|पासवर्ड|ओटीपी|गुप्त कोड|लॉग इन""")
    fun ordinary(pkg: String, label: String = ""): Boolean {
        val id = pkg.lowercase(Locale.ROOT)
        return id.isNotBlank() && id != "android" && !system.containsMatchIn(id) &&
            !privateApp.containsMatchIn(id) && !privateApp.containsMatchIn(label.lowercase(Locale.ROOT))
    }

    fun protectedField(label: String, id: String?) =
        confidential.containsMatchIn(label.lowercase(Locale.ROOT)) ||
            confidential.containsMatchIn(id.orEmpty().substringAfterLast('/').replace('_',' ').lowercase(Locale.ROOT))

    fun permitted(pkg: String, all: Boolean, included: Set<String>, excluded: Set<String>) =
        pkg !in excluded && (all || pkg in included) && ordinary(pkg)
}
