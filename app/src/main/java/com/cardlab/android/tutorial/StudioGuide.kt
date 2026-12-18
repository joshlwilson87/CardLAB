package com.cardlab.android.tutorial

object StudioGuide {
    const val ID = "studio-design"
    const val SELECT = "studio.select"
    const val CANVA = "studio.canva"
    const val REFRESH = "studio.refresh"
    const val REAR = "studio.rear"
    const val TRACKLIST = "studio.tracklist"
    const val SAVE = "studio.save"
    const val QUEUE = "studio.queue"
    const val EXPORT = "studio.export"
    val entry = GuideMenuEntry(
        GuideDefinition(ID, 1, listOf(
            GuideStep("select", "Choose a playlist or an existing design to open the editor.", GuideStepKind.ACTION, SELECT, "studio.editor.ready"),
            GuideStep("canva", "Create or edit the front artwork in Canva. Keep it to one page and let Canva save your changes. Return to CardLAB when finished — no download, export or sharing in Canva is needed. You can skip this if your artwork is ready.", GuideStepKind.ACTION, CANVA, "studio.canva.opened", optional = true),
            GuideStep("refresh", "Back in CardLAB, refresh the artwork if it has not updated automatically. Skip if the correct artwork is already visible.", GuideStepKind.ACTION, REFRESH, "studio.artwork.ready", optional = true),
            GuideStep("rear", "Switch to the rear of the card.", GuideStepKind.ACTION, REAR, "studio.rear.selected"),
            GuideStep("tracklist", "Generate a rear tracklist from the linked playlist, or skip to keep your existing design.", GuideStepKind.ACTION, TRACKLIST, "studio.tracklist.ready", optional = true),
            GuideStep("save", "Save your design.", GuideStepKind.ACTION, SAVE, "studio.saved"),
            GuideStep("finish", "Your design is saved. Use the printing guide to prepare a label sheet.", GuideStepKind.INFORMATION, completionEvent = "finish")
        )), "Design a card", "Create front artwork and a rear tracklist in Card Studio.", "Design and print")
    val printEntry = GuideMenuEntry(
        GuideDefinition("studio-print", 1, listOf(
            GuideStep("select", "Open the design you want to print.", GuideStepKind.ACTION, SELECT, "studio.editor.ready"),
            GuideStep("queue", "Add the desired card face to the print queue. Repeat for other faces as needed.", GuideStepKind.ACTION, QUEUE, "studio.queued"),
            GuideStep("export", "Open the print queue and export your label PDF. Choose where to save it in the file picker. When printing, use actual size (100 percent), not fit-to-page.", GuideStepKind.ACTION, EXPORT, "studio.pdf.ready"),
            GuideStep("finish", "Print at actual size (100 percent), without fit-to-page scaling. Check alignment before printing on label stock.", GuideStepKind.INFORMATION, completionEvent = "finish")
        )), "Print card labels", "Prepare and export a correctly sized label sheet.", "Design and print")
}
