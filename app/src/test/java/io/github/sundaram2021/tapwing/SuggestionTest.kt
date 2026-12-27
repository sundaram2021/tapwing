package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test

class SuggestionTest {
    private val review = SuggestionReview()
    private val proposal = checkNotNull(Suggestion.fromCompleted("PLAN\nopen Clock\ntimer 5 minutes"))

    @Test fun everyStepNeedsAnIndependentDecision() {
        assertNull(review.confirm(2))
        review.offer(proposal,10)
        val first = checkNotNull(review.confirm(11))
        assertEquals(Command.Open("Clock"),first.command)
        assertNull(review.confirm(12))
        review.offer(checkNotNull(first.next()),13)
        val second = checkNotNull(review.confirm(14))
        assertEquals(Command.Timer(300),second.command)
        assertNull(second.next())
        assertNull(review.confirm(15))
    }
    @Test fun expiredReplacedAndCanceledReviewsCannotLaunch() {
        review.offer(proposal,10)
        assertNull(review.confirm(30010))
        review.offer(proposal,10)
        review.cancel()
        assertNull(review.confirm(12))
        review.offer(proposal,20)
        review.offer(checkNotNull(proposal.next()),21)
        assertEquals("Step 2 of 2",review.confirm(22)?.position)
    }
    @Test fun neverAcceptDeviceChangesUnboundedOrDisguisedText() {
        for (bad in listOf("ACTION volume 30%", "ACTION tap Pay", "ACTION open Ca\u202emera",
            "ACTION move Test to tomorrow","ACTION text 5551234 " + "z".repeat(200),
            "PLAN\nopen Calendar\ntap 1", "ACTION open Gmail\nACTION open Maps")) {
            assertNull(bad,Suggestion.fromCompleted(bad))
        }
    }
}
