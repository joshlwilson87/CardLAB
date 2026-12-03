package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StudioPrintItem(val design:StudioDesign,val back:Boolean=false,val copies:Int=1) {
    init {require(copies in 1..100);require(!back || design.backLayers!=null)}
}

object StudioPrint {
    fun export(queue:List<StudioPrintItem>,images:Map<String,Bitmap>,out:OutputStream) {
        require(queue.sumOf{it.copies} in 1..200)
        val items=queue.flatMap{item->List(item.copies){item}}
        val placements=StudioGeometry.pack(items.map{it.design.dimensions})
        val pdf=PdfDocument()
        try {
            for((index,rows) in placements.groupBy{it.page}) {
                val page=pdf.startPage(PdfDocument.PageInfo.Builder(595,842,index+1).create())
                val canvas=page.canvas
                for(p in rows) {
                    val item=items[p.index]
                    canvas.save()
                    canvas.translate(StudioGeometry.points(p.x),StudioGeometry.points(p.y))
                    if(p.rotated){canvas.translate(StudioGeometry.points(p.width),0f);canvas.rotate(90f)}
                    StudioLayerRenderer.draw(canvas,item.design,images,item.back)
                    canvas.restore()
                }
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=7f}
                val x=StudioGeometry.points(10.0)
                val bleeds=rows.map{items[it.index].design.dimensions.bleed}.distinct()
                val instruction=when {
                    bleeds==listOf(1.0)->"Print at 100%. Cut 1 mm inside border. Round corners."
                    bleeds.size==1->"Print at 100%. Cutting allowance: ${bleeds.first()} mm."
                    else->"Print at 100%. Mixed cutting allowances: check project dimensions."
                }
                canvas.drawText(instruction,x,StudioGeometry.points(286.0),paint)
                val y=StudioGeometry.points(290.0)
                val end=x+StudioGeometry.points(50.0)
                canvas.drawLine(x,y,end,y,paint)
                canvas.drawLine(x,y-2,x,y+2,paint);canvas.drawLine(end,y-2,end,y+2,paint)
                canvas.drawText("50 mm calibration",end+5,y+2,paint)
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {pdf.close()}
    }
    suspend fun shareIntent(context:Context,queue:List<StudioPrintItem>,images:Map<String,Bitmap>):Intent =
        withContext(Dispatchers.IO) {
            val dir=File(context.cacheDir,"studio-exports").apply{mkdirs()}
            val cutoff=System.currentTimeMillis()-7L*24*60*60*1000
            dir.listFiles()?.filter{it.isFile && it.name.startsWith("CardLAB-") && it.extension=="pdf" && it.lastModified()<cutoff}?.forEach{it.delete()}
            val file=File(dir,"CardLAB-${UUID.randomUUID()}.pdf")
            try {file.outputStream().use{export(queue,images,it)}} catch(e:Exception){file.delete();throw e}
            val uri=FileProvider.getUriForFile(context,context.packageName+".studio",file)
            Intent.createChooser(Intent(Intent.ACTION_SEND).apply{
                type="application/pdf";putExtra(Intent.EXTRA_STREAM,uri)
                clipData=android.content.ClipData.newRawUri("CardLAB PDF",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },"Share print sheet")
        }
}
