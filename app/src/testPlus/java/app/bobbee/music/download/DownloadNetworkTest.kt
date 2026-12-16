package app.bobbee.music.download

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Only on Wi-Fi": a download never carries on over mobile data, and the job always suits the setting. */
class DownloadNetworkTest {
    @Test fun aFailedReadWithoutWifiWaitsInsteadOfTryingAgain() {
        // Wi-Fi went: the song waits, however many tries are left.
        assertEquals(Retry.Next.Wait, Retry.next(1, allowed = false))
        assertEquals(Retry.Next.Wait, Retry.next(9, allowed = false))
        // Otherwise a short pause, longer each time, then it gives up after the fourth failure in a row.
        assertEquals(Retry.Next.Again(1000), Retry.next(1, allowed = true))
        assertEquals(Retry.Next.Again(2000), Retry.next(2, allowed = true))
        assertEquals(Retry.Next.Again(4000), Retry.next(3, allowed = true))
        assertEquals(Retry.Next.GiveUp, Retry.next(4, allowed = true))
    }

    @Test fun theRunningJobTakesNewSongsWhenItSuitsTheSetting() {
        assertEquals(JobPlan.Action.Running, JobPlan.of(running = true, pending = null, wifiOnly = true))
        assertEquals(JobPlan.Action.Running, JobPlan.of(running = false, pending = null, wifiOnly = false))
        // Android reports the running job as scheduled too; the running one decides.
        assertEquals(JobPlan.Action.Running, JobPlan.of(running = true, pending = true, wifiOnly = true))
    }

    @Test fun aJobForTheWrongNetworkIsReplaced() {
        // "Only on Wi-Fi" turned on while songs download over mobile data: they stop and wait for Wi-Fi.
        assertEquals(JobPlan.Action.Schedule, JobPlan.of(running = false, pending = false, wifiOnly = true))
        // Turned off while they wait for Wi-Fi: they go now.
        assertEquals(JobPlan.Action.Schedule, JobPlan.of(running = null, pending = true, wifiOnly = false))
        assertEquals(JobPlan.Action.Schedule, JobPlan.of(running = true, pending = true, wifiOnly = false))
    }

    @Test fun aScheduledJobThatSuitsIsLeftToRun() {
        // Waiting for Wi-Fi already: nothing to do (scheduling again would only start the wait over).
        assertEquals(JobPlan.Action.Pending, JobPlan.of(running = null, pending = true, wifiOnly = true))
        assertEquals(JobPlan.Action.Pending, JobPlan.of(running = null, pending = false, wifiOnly = false))
        assertEquals(JobPlan.Action.Schedule, JobPlan.of(running = null, pending = null, wifiOnly = true))
    }
}
