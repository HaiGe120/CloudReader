package io.github.haige120.cloudreader.core

import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.model.BookRecord
import org.junit.Assert.*
import org.junit.Test

class PresentationTest {

    @Test fun openingAnOlderBookDoesNotMoveItsShelfEntry() {
        val first = book("first", 100.0).copy(addedAt = 2.0)
        val second = book("second", 200.0).copy(addedAt = 1.0)
        val state = LibraryPresentation(listOf(second, first))
        assertEquals("second", state.continuing?.id)
        assertEquals(listOf(first, second), state.ordered)
        assertTrue(nextBookRevision(400.0, 300.0) > 400.0)
    }

    @Test fun sortingRespectsSearchAndUsesRecoveredAuthorsAndNaturalNumbers() {
        val part10 = book("a", 20.0).copy(title = "Part 10", addedAt = 3.0, author = "Zoë")
        val part2 = book("b").copy(title = "part 2", addedAt = 2.0)
        val untitled = book("c", 45.0).copy(title = "Other", progress = 1.0)
        val state = LibraryPresentation(listOf(untitled, part2, part10),
            details = mapOf("b" to ShelfDetails("Alice", null)))
        assertEquals(listOf(part10, part2, untitled), state.visible)
        assertEquals(listOf(part2, part10), state.copy(query = "part", order = ShelfOrder.TITLE).visible)
        assertEquals(listOf(part2, part10, untitled), state.copy(order = ShelfOrder.AUTHOR).visible)
        assertEquals(listOf(untitled, part10, part2), state.copy(order = ShelfOrder.RECENT).visible)
        assertEquals(part10, state.copy(filter = ShelfFilter.FINISHED).continuing)
        assertNull(state.copy(books = listOf(untitled, part2)).continuing)
        assertEquals(ShelfOrder.DEFAULT, ShelfOrder.fromPreference("unknown"))
    }

    @Test fun historyScopesByBookAndSharingHonorsTheCurrentDraftAndConsent() {
        val chat = io.github.haige120.cloudreader.core.model.ChatRecord("1", "Question", listOf(
            io.github.haige120.cloudreader.core.model.ChatMessage("m1", "user", "old question", 1.0),
            io.github.haige120.cloudreader.core.model.ChatMessage("m2", "assistant", "private reply", 2.0)
        ), bookID = "BookA", selectedText = "stale selection", modifiedAt = 2.0)
        val chats = listOf(chat, chat.copy(id = "2", bookID = "BookB", modifiedAt = 3.0))
        assertEquals(listOf(chat), conversationsFor(chats, "booka"))
        assertEquals("2", conversationsFor(chats, null).first().id)
        assertEquals("old question", shareQuestion("", chat, false, "Title", "about", "selection", "context"))
        assertEquals("new question", shareQuestion(" new question ", chat, false, "Title", null, null, null))
        assertEquals("Book: Title\n\nSelected passage:\nvisible\n\nQuestion:\nnew question",
            shareQuestion("new question", chat, true, "Title", null, "visible", null))
    }

    @Test fun onlySameBookHistoryCanKeepAPassageAndSharedExcerptsAreBounded() {
        assertTrue(matchesReaderBook("bookA", "BOOKA"))
        assertFalse(matchesReaderBook("bookA", "bookB"))
        assertFalse(matchesReaderBook(null, null))
        assertFalse(matchesReaderBook("", ""))
        val selection = "a".repeat(18_000)
        val nearby = "b".repeat(18_000)
        val shared = shareQuestion("Why?", null, true, null, null, selection + "overflow", nearby + "overflow")
        assertTrue(shared.contains(selection))
        assertTrue(shared.contains(nearby))
        assertFalse(shared.contains("overflow"))
    }

    @Test fun portablePdfResumeMatchesAppleAndAndroidPageFractions(){
        assertEquals(0,resumePdfPage(0.0,5));assertEquals(0,resumePdfPage(.2,5))
        assertEquals(3,resumePdfPage(.8,5));assertEquals(4,resumePdfPage(1.0,5))
        assertEquals(0,resumePdfPage(Double.NaN,5));assertEquals(0,resumePdfPage(.5,0))
    }
    @Test fun portableComicResumeRetainsEndpointsAndMiddlePage(){
        assertEquals(0,resumeComicPage(0.0,5));assertEquals(2,resumeComicPage(.5,5))
        assertEquals(4,resumeComicPage(1.0,5));assertEquals(0,resumeComicPage(Double.POSITIVE_INFINITY,5))
    }
    @Test fun portableReflowResumeSplitsGlobalProgressAcrossChapters(){
        assertEquals(1,resumeReflowPosition(.8,2).first)
        assertEquals(.6,resumeReflowPosition(.8,2).second,0.00001)
        assertEquals(1 to 1.0,resumeReflowPosition(1.0,2))
        assertEquals(0 to 0.0,resumeReflowPosition(Double.NaN,2))
    }
    private fun book(id:String,opened:Double?=null,favorite:Boolean=false)=BookRecord(id,"Book $id",fileName="$id.txt",format="txt",addedAt=1.0,lastOpenedAt=opened,isBookmarked=favorite,modifiedAt=1.0)
    @Test fun continueAndFilterShareTheSamePolicy(){
        val books=listOf(book("new"),book("old",2.0,true),book("latest",3.0))
        val state=LibraryPresentation(books,"old",true)
        assertEquals("latest",state.continuing?.id);assertEquals(listOf("old"),state.visible.map{it.id})
    }
    @Test fun spreadsFallBackOnCompactWindowsWithoutChangingThePreference(){
        val appearance=ReadingAppearance(layout=ReaderLayout.SPREAD)
        assertEquals(1,appearance.columns(699));assertEquals(2,appearance.columns(700));assertEquals(ReaderLayout.SPREAD,appearance.layout)
    }
    @Test fun comicSpreadsKeepOddLastPageAndCompactFallback(){
        val style=ReadingAppearance(layout=ReaderLayout.SPREAD)
        assertEquals(listOf(0,1),comicSpread(1,5,style,900))
        assertEquals(listOf(4),comicSpread(4,5,style,900))
        assertEquals(listOf(3),comicSpread(3,5,style,400))
    }
}
