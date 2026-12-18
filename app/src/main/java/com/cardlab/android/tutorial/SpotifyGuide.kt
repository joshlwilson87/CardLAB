package com.cardlab.android.tutorial

/** Workflow contract; do not expose in the menu until its targets and events are wired. */
object SpotifyGuide {
    const val ID = "spotify-seal"
    const val START = "spotify.start"
    const val YOTO = "spotify.yoto.authorize"
    const val CONNECT = "spotify.connect"
    const val SELECT = "spotify.playlist.select"
    const val REVIEW = "spotify.review"
    const val SEAL = "spotify.seal"
    const val AUDIO = "spotify.audio.refresh"
    const val SUBMIT = "spotify.submit"
    const val PROCESS = "guide.job.process"
    const val OPEN = "spotify.job.open"
    const val WRITE = "spotify.card.write"

    val entry = GuideMenuEntry(
        GuideDefinition(ID, 2, listOf(
            GuideStep("start", "From Home, tap Make a music playlist. Or use the Create tab and choose Spotify playlists.", GuideStepKind.ACTION,
                START, "creation.opened"),
            GuideStep("yoto", "Authorize Yoto in your browser with permission to create personal playlists, then return to CardLAB.", GuideStepKind.ACTION,
                YOTO, "yoto.ready", skipWhenFact = "yoto.ready"),
            GuideStep("spotify", "Connect Spotify, complete sign-in and grant access, then return to CardLAB to browse your playlists.", GuideStepKind.ACTION,
                CONNECT, "spotify.ready", skipWhenFact = "spotify.ready"),
            GuideStep("choose", "Choose the Spotify playlist you want to recreate. If none appear, clear the search and tap Refresh playlists. CardLAB imports track information, not Spotify audio.",
                GuideStepKind.ACTION, SELECT, "review.ready"),
            GuideStep("review", "For missing tracks, tap Review suggested matches (or Find video). Tap Open to check a suggestion, then Use link if correct, or Search YouTube for another. A link is not audio. If using Seal, finish the permitted downloads there, return here and tap Refresh audio. Approve matched audio, skip unwanted tracks, and minimise the guide while you work.",
                GuideStepKind.INFORMATION, REVIEW, "review.confirmed"),
            GuideStep("seal", "Use Download with Seal for permitted recordings that still need audio. Finish the downloads in Seal, then return to CardLAB and tap Refresh audio. If your audio is already ready, skip Seal and its return step.",
                GuideStepKind.ACTION, SEAL, "seal.opened", optional = true),
            GuideStep("return", "Back in CardLAB? When your permitted downloads are ready, continue to refresh or import the audio.",
                GuideStepKind.INFORMATION, completionEvent = "seal.returned", optional = true),
            GuideStep("audio", "Tap Refresh audio or choose audio files from More. Approve matched recordings and skip unwanted tracks until your playlist is ready.",
                GuideStepKind.ACTION, AUDIO, "audio.ready"),
            GuideStep("submit", "Check the playlist and submit it to Yoto.", GuideStepKind.ACTION,
                SUBMIT, "job.submitted"),
            GuideStep("processing", "Open the newly queued playlist job. Start processing if required, then wait for Yoto verification.",
                GuideStepKind.WAIT, completionEvent = "job.verified"),
            GuideStep("open", "Open your completed playlist.", GuideStepKind.ACTION, OPEN, "playlist.opened"),
            GuideStep("write", "Choose the write option for your own compatible NFC card.", GuideStepKind.ACTION,
                WRITE, "write.armed", optional = true),
            GuideStep("verify", "Hold the card against your phone until CardLAB confirms the write.",
                GuideStepKind.WAIT, completionEvent = "write.verified", optional = true),
            GuideStep("finish", "Your playlist is ready. You can use Card Studio to create and print a matching label.",
                GuideStepKind.INFORMATION, completionEvent = "finish")
        )),
        "Create a Spotify playlist card",
        "Import a playlist, find permitted audio, create it in Yoto and write a card.",
        "Create content"
    )
}
