package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test

class PhoneCommandTest {
    private val search = Control("Search","button",10,20,80,70)
    private val editor = Control("Notes","editor",12,100,220,160,true,true)
    private val screen = PhoneScreen("example.app",42,listOf(search,editor))
    private val review = PhoneReview()

    @Test fun inAppSearchRequiresTheExactReviewedControlPair() {
        val field = editor.copy(name = "Search books")
        val form = screen.copy(controls = listOf(search,field))
        assertEquals(PhoneCommand.SearchHere("Dune & Us"),PhoneCommand.parse("Search here for Dune & Us"))
        assertEquals(PhoneCommand.Confirm(true,true),PhoneCommand.parse("confirm search"))
        assertFalse(review.stage(screen,1,"Dune",0,true))
        assertFalse(review.stage(form.copy(controls = listOf(search,field,search)),1,"Dune",0,true))
        assertTrue(review.stage(form,1,"Dune",0,true))
        assertNull(review.take(form,1,true))
        assertTrue(review.stage(form,1,"Dune",2,true))
        assertNull(review.take(form.copy(window = 8),3,true,true))
        assertTrue(review.stage(form,1,"Dune",4,true))
        assertEquals(PhoneReview.Approved(1,"Dune",0),review.take(form,5,true,true))
        assertNull(review.take(form,6,true,true))
    }

    @Test fun incompleteLocalSearchNeverBecomesWebSearch() {
        for (words in listOf("Search here","search here for", "Please search in this app for " + "A".repeat(301))) {
            assertTrue(PhoneCommand.inAppSearch(words))
            assertNull(PhoneCommand.parse(words))
        }
        assertFalse(PhoneCommand.inAppSearch("Search Hereford"))
        assertEquals(PhoneCommand.SearchHere("Dune"),PhoneCommand.parse("Please search in this app for Dune"))
    }

    @Test fun onlyCompleteCommandsAreAccepted() {
        assertEquals(PhoneCommand.Navigate.HOME, PhoneCommand.parse("Please go home."))
        assertEquals(PhoneCommand.Navigate.BACK, PhoneCommand.parse("Go back!"))
        assertEquals(PhoneCommand.Navigate.RECENTS, PhoneCommand.parse("Switch apps"))
        assertEquals(PhoneCommand.Scroll(true), PhoneCommand.parse("scroll down"))
        assertEquals(PhoneCommand.Scroll(false), PhoneCommand.parse("page up"))
        assertEquals(PhoneCommand.Read, PhoneCommand.parse("Read controls"))
        assertEquals(PhoneCommand.Hide, PhoneCommand.parse("clear pointer"))
        assertEquals(PhoneCommand.Numbers, PhoneCommand.parse("Show numbers"))
        for (text in listOf("Don't go home", "tap", "tap Search and press buy", "tap 2 then tap 3",
            "open Clock then open settings","open Phone\nopen Maps","tap \u202eSearch","type " + "x".repeat(301)))
            assertNull(text, PhoneCommand.parse(text))
    }

    @Test fun phoneControlDoesNotInterpretUserDataAsCommands() {
        assertEquals(PhoneCommand.Ask("where is my camera?"),PhoneCommand.parse("Ask ChatGPT, where is my camera?"))
        assertEquals(PhoneCommand.Type("go home then open Maps"),PhoneCommand.parse("type go home then open Maps"))
        assertEquals(PhoneCommand.Launch(Command.Open("Clock")),PhoneCommand.parse("Could you open Clock"))
        assertEquals(PhoneCommand.Launch(Command.Timer(300)),PhoneCommand.parse("Set a timer for five minutes"))
        assertEquals(PhoneCommand.Target("library",true),PhoneCommand.parse("Point to Library"))
        assertEquals(PhoneCommand.Target("two",false),PhoneCommand.parse("Tap two"))
        assertNull(PhoneCommand.parse("ACTION open Clock"))
        assertNull(PhoneCommand.parse("PLAN\nopen Camera\nopen Clock"))
    }

    @Test fun theVoiceBarCanBeMovedWithoutReachingIt() {
        for (utterance in listOf("move bar", "Move the voice bar.", "Please move the bar"))
            assertEquals(PhoneCommand.MoveBar,PhoneCommand.parse(utterance))
        assertEquals(PhoneCommand.Type("move bar"),PhoneCommand.parse("type move bar"))
        assertNull(PhoneCommand.parse("move bar then tap 1"))
    }

    @Test fun aNumberAlwaysNeedsTheDisplayedMap() {
        assertNull(review.find(screen,"1",0))
        review.number(screen,1)
        assertEquals(0,review.find(screen,"number one",2))
        assertEquals(1,review.find(screen,"2",3))
        for (label in listOf("0","-1","three","number search"))
            assertNull(review.find(screen,label,5))
        assertNull(review.find(screen.copy(window = 3),"1",6))
        assertNull(review.find(screen.copy(controls = screen.controls.reversed()),"1",7))
        assertNull(review.find(screen,"1",30001))
    }

    @Test fun labelsMustBeExactAndUnique() {
        assertEquals(0,review.find(screen,"SEARCH",1))
        assertNull(review.find(screen,"Sea",1))
        assertNull(review.find(screen.copy(controls=listOf(search,search.copy(id="other"))),"Search",1))
    }

    @Test fun approvalsExpireAndCanOnlyBeConsumedOnce() {
        assertTrue(review.stage(screen,0,null,10))
        assertEquals(PhoneReview.Approved(0,null),review.take(screen,15009,false))
        assertNull(review.take(screen,15009,false))
        assertTrue(review.stage(screen,0,null,10))
        assertNull(review.take(screen,15010,false))
        assertTrue(review.stage(screen,0,null,10))
        review.clear()
        assertNull(review.take(screen,11,false))
    }

    @Test fun aDifferentAppLayoutOrWindowConsumesThePendingAction() {
        for (changed in listOf(screen.copy(app="other"),screen.copy(window=7),
            screen.copy(controls=listOf(search.copy(top=22),editor)),
            screen.copy(controls=listOf(search.copy(name="Share"),editor)),
            screen.copy(controls=listOf(search,editor.copy(empty=false))))) {
            assertTrue(review.stage(screen,0,null,0))
            assertNull(review.take(changed,1,false))
            assertNull(review.take(screen,2,false))
        }
    }

    @Test fun typingCannotReplaceDraftsOrRunOnTapApproval() {
        assertFalse(review.stage(screen,0,"Hello",0))
        assertFalse(review.stage(screen.copy(controls=listOf(editor.copy(empty=false))),0,"Hello",0))
        assertFalse(review.stage(screen,1,"Hello\n",0))
        assertTrue(review.stage(screen,1,"Hello",1))
        assertNull(review.take(screen,2,false))
        assertNull(review.take(screen,3,true))
        assertTrue(review.stage(screen,1,"Hello",4))
        assertEquals(PhoneReview.Approved(1,"Hello"),review.take(screen,5,true))
        assertEquals(PhoneCommand.Confirm(true),PhoneCommand.parse("confirm typing"))
        assertEquals(PhoneCommand.Confirm(false),PhoneCommand.parse("confirm tap"))
    }

    @Test fun sensitiveAndConsequentialLabelsAreExcluded() {
        for (name in listOf("Pay now","Send","Allow","Confirm purchase","DELETE","Transfer","Uninstall",
            "Verify","PIN","Emergency call","Sign in","Code 4321","  ","Buy\u200b now","Password")) {
            assertFalse(name,review.permitted(name))
            assertFalse(review.stage(screen.copy(controls=listOf(search.copy(name=name))),0,null,0))
        }
    }

    @Test fun newTargetAndNewMapInvalidateOlderConfirmations() {
        review.stage(screen,0,null,0)
        review.cancelPending()
        assertNull(review.take(screen,1,false))
        review.stage(screen,0,null,2)
        review.number(screen,3)
        assertNull(review.take(screen,4,false))
    }
}
