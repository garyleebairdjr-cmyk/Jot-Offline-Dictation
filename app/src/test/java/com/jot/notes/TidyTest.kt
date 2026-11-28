package com.jot.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class TidyTest {
    @Test fun rawTextGetsCapitalAndFullStop() =
        assertEquals("Thanks for coming in early today.", Tidy.tidy("thanks for coming in early today"))

    @Test fun questionStarterGetsQuestionMark() =
        assertEquals("Does anyone have questions?", Tidy.tidy("does anyone have questions"))

    @Test fun onlyTheLastSentenceDecidesTheEndMark() =
        assertEquals("Does it work? I think it does.", Tidy.tidy("does it work? i think it does"))

    @Test fun trailingCommaBecomesFullStop() =
        assertEquals("Thanks for coming in early today.", Tidy.tidy("Thanks for coming in early today,"))

    @Test fun pronounIAndContractions() =
        assertEquals("I said I'm sure I'll go.", Tidy.tidy("i said i'm sure i'll go"))

    @Test fun daysAndMonthsCapitalisedButNotMay() =
        assertEquals("See you on Tuesday in June, it may rain.", Tidy.tidy("see you on tuesday in june, it may rain"))

    @Test fun sentenceAfterFullStopIsCapitalised() =
        assertEquals("One more thing. The coffee machine is broken.", Tidy.tidy("one more thing. the coffee machine is broken"))

    @Test fun keepsExistingPunctuationAndSpacing() =
        assertEquals("Hello, world!", Tidy.tidy("  hello ,  world! "))

    @Test fun lineCutOffMidSentenceStaysOpen() {
        val cut = Tidy.tidy("The coffee machine, the")
        assertEquals("The coffee machine, the", cut)
        assertEquals(true, Tidy.endsOpen(cut))
        assertEquals("kitchen is broken again.", Tidy.tidy("Kitchen is broken again", continuesPrevious = true))
    }

    @Test fun continuationStillCapitalisesI() =
        assertEquals("I think so.", Tidy.tidy("i think so", continuesPrevious = true))

    @Test fun particlesCanEndASentence() =
        assertEquals("Come in. I think so.", Tidy.tidy("come in. i think so"))

    @Test fun auxiliaryQuestionGetsQuestionMarkEvenIfModelEndedWithFullStop() =
        assertEquals("Can someone book the small conference room?", Tidy.tidy("Can someone book the small conference room."))

    @Test fun whStatementKeepsFullStop() =
        assertEquals("What I mean is simple.", Tidy.tidy("What I mean is simple."))

    @Test fun emptyStaysEmpty() = assertEquals("", Tidy.tidy("  , "))
}
