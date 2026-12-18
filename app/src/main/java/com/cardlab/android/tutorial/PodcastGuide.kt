package com.cardlab.android.tutorial

/** Enable in the guide menu only after navigation and event integration. */
object PodcastGuide {
    const val ID = "podcast-card"
    const val FEED = "podcast.feed"
    const val MODE = "podcast.mode"
    const val QUEUE = "podcast.queue"
    val entry = GuideMenuEntry(
        GuideDefinition(ID, 1, listOf(
            GuideStep("yoto", "Authorize Yoto in your browser to create a personal listening collection, then return to CardLAB.", GuideStepKind.ACTION,
                SpotifyGuide.YOTO, "yoto.ready", skipWhenFact = "yoto.ready"),
            GuideStep("feed", "Copy the Spotify show or episode link first, then return to CardLAB and paste it, or add a permitted RSS feed directly. If Spotify asks you to sign in, return to CardLAB afterwards. Choose the feed you want to use.",
                GuideStepKind.ACTION, FEED, "podcast.feed.ready"),
            GuideStep("mode", "Choose familiar favourites or fresh discoveries, set the episode limit and pin episodes you want to keep.",
                GuideStepKind.INFORMATION, MODE, "podcast.selection.reviewed"),
            GuideStep("submit", "Queue your selected episodes and confirm that you may upload them for personal listening.",
                GuideStepKind.ACTION, QUEUE, "job.submitted"),
            GuideStep("processing", "Open the newly queued playlist job. Start processing if required, then wait for Yoto verification.",
                GuideStepKind.WAIT, completionEvent = "job.verified"),
            GuideStep("open", "Open the verified playlist.", GuideStepKind.ACTION, SpotifyGuide.OPEN, "playlist.opened"),
            GuideStep("write", "Choose the write option for a compatible card you own.", GuideStepKind.ACTION,
                SpotifyGuide.WRITE, "write.armed", optional = true),
            GuideStep("verify", "Hold the card against your phone until the write is verified.",
                GuideStepKind.WAIT, completionEvent = "write.verified", optional = true),
            GuideStep("finish", "Your podcast collection is ready. Return to Podcasts to refresh episodes and queue a new sync when needed.",
                GuideStepKind.INFORMATION, completionEvent = "finish")
        )),
        "Create a podcast card", "Find a feed, curate episodes and create a personal Yoto collection.", "Create content"
    )
}
