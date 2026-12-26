package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.auth.credentials
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GrantTest {
    private val registration = JSONObject().put("host", "phone").put("client", "app").put("sub", "user")
    private val grant = JSONObject().put("access_token", "first").put("refresh_token", "original")
        .put("scope", "openid chatgpt.tokens.use.direct").put("expires_in", 3600)
    private val account = credentials(registration, grant, 100)
    private val refresh = JSONObject().put("access_token", "next").put("expires_in", 1800)

    @Test fun refreshKeepsOmittedFieldsAndUsesNewExpiry() {
        val renewed = credentials(account, refresh, 3650)
        assertEquals("next", renewed.getString("access"))
        assertEquals("original", renewed.getString("refresh"))
        assertEquals(grant.getString("scope"), renewed.getString("scope"))
        assertEquals(5450L, renewed.getLong("until"))
    }

    @Test fun rotatingRefreshDoesNotChangeThePendingSnapshot() {
        val renewed = credentials(account, refresh.put("refresh_token", "replacement"), 3650)
        assertEquals("replacement", renewed.getString("refresh"))
        assertEquals("original", account.getString("refresh"))
    }

    @Test fun missingOrWithdrawnPermissionKeepsOnlyVerifiedRegistration() {
        for (disabled in listOf(credentials(registration, refresh, 1),
            credentials(account, refresh.put("scope", "openid"), 2))) {
            assertEquals(3, disabled.length())
            assertEquals("phone", disabled.getString("host"))
            assertEquals("user", disabled.getString("sub"))
            assertEquals("app", disabled.getString("client"))
        }
    }
}
