package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test

class ScreenRouteTest {
    @Test fun spokenNamesAllowSpacingButNeverSubstrings() {
        assertTrue(AppNames.matches("PodcastPlayer","podcast player"))
        assertTrue(AppNames.matches("Pocket-Notes","Pocket Notes"))
        assertFalse(AppNames.matches("Pocket Notes Pro","Pocket Notes"))
        assertFalse(AppNames.matches("Notes",""))
        assertFalse(AppNames.matches("My\u202eDocs","MyDocs"))
    }

    @Test fun anyLauncherNameAndRealLabels() {
        assertEquals(ScreenRoute("Field Notes",listOf(ScreenRoute.Tap("journal"),ScreenRoute.Scroll("down"),
            ScreenRoute.Tap("title"),ScreenRoute.Edit("My day."))),
            ScreenRoute.parse("Open Field Notes and tap Journal then swipe up then focus Title then type My day."))
        assertEquals(ScreenRoute("Clock",listOf(ScreenRoute.Tap("stopwatch"))),
            ScreenRoute.parse("Open Clock then tap Stopwatch"))
        assertEquals(ScreenRoute("Photos",listOf(ScreenRoute.Tap("albums",true))),
            ScreenRoute.parse("Photos kholo aur long press Albums"))
        assertEquals(ScreenRoute(null,listOf(ScreenRoute.Scroll("right"))),ScreenRoute.parse("Swipe left"))
        assertEquals(ScreenRoute(null,listOf(ScreenRoute.Tap("favorites"))),ScreenRoute.parse("click on Favorites"))
    }

    @Test fun searchIsNotLimitedToSpecificApps() {
        assertEquals(LiveRequest.Search("City Transit","central station"), LiveRequest.parse("Search in City Transit for central station"))
        assertEquals(LiveRequest.Search("Maps","cafes"),LiveRequest.parse("Search cafes on Maps"))
        assertEquals(LiveRequest.Search("Maps","cafes"),LiveRequest.parse("Maps pe cafes search karo"))
        assertEquals(LiveRequest.Search("Library","tap Delete"),LiveRequest.parse("Open Library then search for tap Delete"))
    }

    @Test fun dataIsNeverANewStep() {
        assertEquals(ScreenRoute("Pages",listOf(ScreenRoute.Edit("Hi then tap Send"))),
            ScreenRoute.parse("open Pages then type Hi then tap Send"))
        for (s in listOf("type Now then tap Send","Ask ChatGPT then tap Books","open Clock then confirm send",
            "open X then tap 4","open X then open Y then tap Buy","open X then tap Accept","tap 1",
            "open Maps then search home then tap Delete","open Maps then tap OK\nthen tap Send",
            "tap A then tap B then tap C then tap D then tap E then tap F"))
            assertNull(s,ScreenRoute.parse(s))
    }

    @Test fun consequentialActionsOnlyAtEndAndNeverInSameTurnAsApproval() {
        assertEquals(ScreenRoute.parse("tap Send"),ScreenRoute.parse("Send it"))
        assertEquals(ScreenRoute.parse("tap Delete"),ScreenRoute.parse("Delete"))
        assertNull(ScreenRoute.parse("Send to Alex"))
        for (label in ScreenRoute.consequential) {
            assertEquals(ScreenRoute(null,listOf(ScreenRoute.Tap(label))),ScreenRoute.parse("tap $label"))
            assertEquals(ScreenRoute(null,listOf(ScreenRoute.Approve(label))),ScreenRoute.parse("confirm $label"))
            assertNull(ScreenRoute.parse("tap $label then tap Continue"))
            assertNull(ScreenRoute.parse("long press $label"))
        }
        for (s in listOf("tap Send then confirm send","confirm tap","confirm pay","tap Install",
            "tap Pay","tap Sign in","tap Verify","tap PIN","tap Transfer","tap Password"))
            assertNull(s,ScreenRoute.parse(s))
    }

    @Test fun oneConsentWithDenyOverridesAndLegacyIsolation() {
        val app = "com.example.reader"
        val none = emptySet<String>()
        assertTrue(AppAccess.permitted(app,true,none,none))
        assertFalse(AppAccess.permitted(app,false,none,none))
        assertTrue(AppAccess.permitted(app,false,setOf(app),none))
        assertFalse(AppAccess.permitted(app,true,setOf(app),setOf(app)))
        assertFalse(AppAccess.permitted(app,false,setOf(app),setOf(app)))
        for (id in listOf("android","com.android.settings","com.android.systemui","com.google.android.permissioncontroller",
            "com.android.packageinstaller","com.example.mobilebanking","com.phonepe.app","com.google.android.apps.nbu.paisa.user.tez",
            "net.one97.paytm","org.bitwarden.mobile","com.example.authenticator","com.hidden.vault"))
            assertFalse(id,AppAccess.permitted(id,true,setOf(id),none))
        assertFalse(AppAccess.ordinary(app,"My Bank"))
        for (name in listOf("Verification code","Private space","Safe folder","CVV","OTP","Password"))
            assertTrue(name,AppAccess.protectedField(name,null))
        assertTrue(AppAccess.protectedField("Entry","pkg:id/enter_pin"))
    }

    @Test fun gridContainsOnlyRealTargets() {
        val area = Control("Grid",null,0,0,300,600)
        val buttons = listOf(Control("One",null,0,0,50,50),Control("Two",null,100,200,200,400),
            Control("Three",null,250,550,300,600))
        assertEquals(listOf(0),VoiceGrid.select(buttons,area,1))
        assertEquals(listOf(1),VoiceGrid.select(buttons,area,5))
        assertEquals(listOf(2),VoiceGrid.select(buttons,area,9))
        for (n in listOf(0,2,3,10)) assertTrue(VoiceGrid.select(buttons,area,n).isEmpty())
        assertEquals(PhoneCommand.Grid(),PhoneCommand.parse("Show grid"))
        assertEquals(PhoneCommand.Grid(5),PhoneCommand.parse("Grid five"))
        assertEquals(PhoneCommand.Grid(9),PhoneCommand.parse("Zoom 9"))
        assertNull(PhoneCommand.parse("grid 0"))
    }
}
