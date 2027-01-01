package app.egpt.android.notify

import android.app.Application
import android.app.NotificationManager
import app.egpt.android.net.Message
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ClearReadTest {
    private val ctx: Application get() = RuntimeEnvironment.getApplication()
    private val chat = ChatRef("app:fake", "Fake chat", "fake", "", "node-fake", "lake")
    private val minute = 1_800_000_000_000L - 1_800_000_000_000L % 60_000

    private fun message(seq: Long) = Message(seq = seq, id = "m$seq", from = "fake", text = "fake line $seq", ts = minute + seq * 1_000, edited = false)

    /** The texts showing, the summary's left out. */
    private fun texts() = ctx.getSystemService(NotificationManager::class.java).activeNotifications
        .filter { it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }
        .map { it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString() }.sorted()

    private fun all() = ctx.getSystemService(NotificationManager::class.java).activeNotifications.size

    @Before fun empty() = Notifier.cancelChat(ctx, chat.key)

    @Test fun readOnesGoNewerAndQuestionsStay() {
        Notifier.show(ctx, chat, message(1), Ask("app:fake", "q1"))
        Notifier.show(ctx, chat, message(2))
        Notifier.show(ctx, chat, message(3))
        assertEquals(setOf("app:fake"), Notifier.showingChats(ctx, "node-fake"))

        Notifier.clearRead(ctx, chat.key, Mark(minute + 2_000, 1))
        assertEquals(listOf("fake line 1", "fake line 3"), texts())
        assertEquals(3, all())
    }

    @Test fun allReadTakesTheSummaryToo() {
        Notifier.show(ctx, chat, message(1))
        Notifier.show(ctx, chat, message(2))
        Notifier.clearRead(ctx, chat.key, Mark(minute + 2_000, 1))
        assertEquals(0, all())
    }

    @Test fun aFailedReplyStays() {
        Notifier.show(ctx, chat, message(1))
        val nid = chat.key.hashCode() * 31 + 2
        Notifier.showReply(ctx, chat, nid, false, "fake failure", failed = true)
        Notifier.clearRead(ctx, chat.key, Mark(minute + 5_000, 1))
        assertEquals(listOf("fake failure"), texts())
    }
}
