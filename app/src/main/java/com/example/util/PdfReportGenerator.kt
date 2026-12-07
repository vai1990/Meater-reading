package com.example.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.data.local.Customer
import com.example.data.local.MeterReading
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfReportGenerator {

    /**
     * Generates a professional A4-sized PDF report for meter readings of a customer.
     * Supports date-wise reporting with multi-page pagination for any number of days.
     */
    fun generatePdfReport(
        context: Context,
        customer: Customer,
        readings: List<MeterReading>,
        dateRangeLabel: String = "All Records"
    ): File {
        val document = PdfDocument()
        val pageWidth = 595 // A4 standard width in points
        val pageHeight = 842 // A4 standard height in points

        // Setup Paints
        val primaryPaint = Paint().apply {
            color = Color.rgb(0, 97, 164)
            isAntiAlias = true
        }

        val primaryTextPaint = Paint().apply {
            color = Color.rgb(0, 97, 164)
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val textPaint = Paint().apply {
            color = Color.rgb(20, 24, 33)
            textSize = 9.5f
            isAntiAlias = true
        }

        val boldPaint = Paint().apply {
            color = Color.rgb(20, 24, 33)
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val headerPaint = Paint().apply {
            color = Color.WHITE
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val subHeaderPaint = Paint().apply {
            color = Color.rgb(209, 228, 255)
            textSize = 9f
            isAntiAlias = true
        }

        val linePaint = Paint().apply {
            color = Color.rgb(220, 226, 235)
            strokeWidth = 1f
            isAntiAlias = true
        }

        val cardBgPaint = Paint().apply {
            color = Color.rgb(245, 248, 253)
            isAntiAlias = true
        }

        val tableHeaderPaint = Paint().apply {
            color = Color.rgb(230, 240, 255)
            isAntiAlias = true
        }

        val greenPaint = Paint().apply {
            color = Color.rgb(16, 185, 129)
            textSize = 8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val redPaint = Paint().apply {
            color = Color.rgb(239, 68, 68)
            textSize = 8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val amberPaint = Paint().apply {
            color = Color.rgb(217, 119, 6)
            textSize = 8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val footerPaint = Paint().apply {
            color = Color.GRAY
            textSize = 7.5f
            isAntiAlias = true
        }

        val rowsPerPage = 22
        val totalPages = if (readings.isEmpty()) 1 else ((readings.size - 1) / rowsPerPage) + 1
        val nowStr = SimpleDateFormat("dd-MMM-yyyy hh:mm a", Locale.getDefault()).format(Date())

        val totalUnits = readings.mapNotNull { it.unitsConsumed }.sum()
        val avgPf = if (readings.isNotEmpty()) readings.map { it.powerFactor }.average() else 0.0

        // 8-column A4 layout (usable width: x=24..571 = 547pt):
        // #, Date & Time, kWh, kVArh Lag, kVArh Lead, kVAh, PF, Remark
        val leftMargin = 24f
        val rightMargin = (pageWidth - 24).toFloat()
        val colX = floatArrayOf(24f, 46f, 136f, 200f, 266f, 332f, 396f, 444f)

        for (pageIndex in 0 until totalPages) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
            val page = document.startPage(pageInfo)
            val canvas: Canvas = page.canvas

            textPaint.color = Color.rgb(20, 24, 33)

            // Draw Top Banner
            val bannerHeight = 62f
            canvas.drawRect(0f, 0f, pageWidth.toFloat(), bannerHeight, primaryPaint)
            canvas.drawText("METERREAD PRO - DAILY METER READING REPORT", leftMargin, 30f, headerPaint)
            canvas.drawText("दैनिक मीटर रीडिंग व पॉवर फॅक्टर रिपोर्ट  |  कालावधी (Period): $dateRangeLabel  |  पान ${pageIndex + 1}/$totalPages", leftMargin, 46f, subHeaderPaint)

            var currentY = 72f

            // Only draw Customer details & Summary box on First Page
            if (pageIndex == 0) {
                // Customer Details Box
                val customerCardRect = RectF(leftMargin, currentY, rightMargin, currentY + 68f)
                canvas.drawRoundRect(customerCardRect, 8f, 8f, cardBgPaint)

                primaryTextPaint.textSize = 9.2f
                canvas.drawText("CUSTOMER DETAILS / ग्राहक तपशील", leftMargin + 12f, currentY + 16f, primaryTextPaint)

                textPaint.textSize = 8.5f
                boldPaint.textSize = 8.5f
                primaryTextPaint.textSize = 8.5f
                canvas.drawText("Name / नाव:", leftMargin + 12f, currentY + 32f, boldPaint)
                canvas.drawText(customer.name.take(34), leftMargin + 94f, currentY + 32f, textPaint)

                canvas.drawText("Meter No. / मीटर:", 310f, currentY + 32f, boldPaint)
                canvas.drawText(customer.meterNumber.take(24), 405f, currentY + 32f, textPaint)

                canvas.drawText("Address / पत्ता:", leftMargin + 12f, currentY + 46f, boldPaint)
                canvas.drawText(customer.address.take(40), leftMargin + 94f, currentY + 46f, textPaint)

                canvas.drawText("Account / CA No:", 310f, currentY + 46f, boldPaint)
                canvas.drawText(if (customer.consumerNumber.isNotBlank()) customer.consumerNumber.take(24) else "N/A", 405f, currentY + 46f, textPaint)

                canvas.drawText("Connection / Load:", leftMargin + 12f, currentY + 60f, boldPaint)
                canvas.drawText("${customer.connectionType} (${customer.sanctionedLoad.ifBlank { "Unspecified" }})", leftMargin + 106f, currentY + 60f, textPaint)

                canvas.drawText("Date Range:", 310f, currentY + 60f, boldPaint)
                canvas.drawText(dateRangeLabel.take(26), 405f, currentY + 60f, primaryTextPaint)

                // Summary Calculations Box
                currentY = 148f
                val summaryRect = RectF(leftMargin, currentY, rightMargin, currentY + 44f)
                canvas.drawRoundRect(summaryRect, 6f, 6f, cardBgPaint)

                boldPaint.textSize = 8.5f
                canvas.drawText("Total Period Records:", leftMargin + 12f, currentY + 18f, boldPaint)
                canvas.drawText("${readings.size} days logged", leftMargin + 122f, currentY + 18f, textPaint)

                canvas.drawText("Total Units Consumed:", leftMargin + 12f, currentY + 34f, boldPaint)
                canvas.drawText(String.format(Locale.US, "%.1f kWh (Units)", totalUnits), leftMargin + 122f, currentY + 34f, primaryTextPaint)

                canvas.drawText("Average Power Factor:", 310f, currentY + 18f, boldPaint)
                val (avgPfPaint, avgPfStatus) = when {
                    avgPf >= 0.95 -> Pair(greenPaint, "Good")
                    avgPf >= 0.85 -> Pair(amberPaint, "Fair")
                    else -> Pair(redPaint, "Low / Penalty")
                }
                avgPfPaint.textSize = 8.5f
                canvas.drawText(String.format(Locale.US, "%.3f (%s)", avgPf, avgPfStatus), 425f, currentY + 18f, avgPfPaint)

                canvas.drawText("Report Generated On:", 310f, currentY + 34f, boldPaint)
                canvas.drawText(nowStr, 425f, currentY + 34f, textPaint)

                currentY = 202f
            } else {
                currentY = 72f
            }

            // Table Header Bar
            canvas.drawRect(leftMargin, currentY, rightMargin, currentY + 20f, tableHeaderPaint)
            boldPaint.textSize = 7.8f
            canvas.drawText("#", colX[0] + 4f, currentY + 14f, boldPaint)
            canvas.drawText("Date & Time", colX[1], currentY + 14f, boldPaint)
            canvas.drawText("kWh", colX[2], currentY + 14f, boldPaint)
            canvas.drawText("kVArh Lag", colX[3], currentY + 14f, boldPaint)
            canvas.drawText("kVArh Lead", colX[4], currentY + 14f, boldPaint)
            canvas.drawText("kVAh", colX[5], currentY + 14f, boldPaint)
            canvas.drawText("PF", colX[6], currentY + 14f, boldPaint)
            canvas.drawText("Remark", colX[7], currentY + 14f, boldPaint)

            currentY += 20f
            canvas.drawLine(leftMargin, currentY, rightMargin, currentY, linePaint)

            // Draw Table Rows for this page
            textPaint.textSize = 7.6f
            boldPaint.textSize = 7.6f
            greenPaint.textSize = 7.6f
            amberPaint.textSize = 7.6f
            redPaint.textSize = 7.6f

            val rowHeight = 19f
            val startIndex = pageIndex * rowsPerPage
            val endIndex = minOf(startIndex + rowsPerPage, readings.size)
            val pageReadings = if (readings.isNotEmpty()) readings.subList(startIndex, endIndex) else emptyList()

            for ((i, item) in pageReadings.withIndex()) {
                val absoluteIndex = startIndex + i
                if (i % 2 == 1) {
                    canvas.drawRect(leftMargin, currentY, rightMargin, currentY + rowHeight, cardBgPaint)
                }

                val pfPaint = when {
                    item.powerFactor >= 0.95 -> greenPaint
                    item.powerFactor >= 0.85 -> amberPaint
                    else -> redPaint
                }

                canvas.drawText("${absoluteIndex + 1}", colX[0] + 4f, currentY + 13f, textPaint)
                canvas.drawText("${item.readingDate} ${item.readingTime.take(5)}", colX[1], currentY + 13f, textPaint)
                canvas.drawText(String.format(Locale.US, "%.1f", item.kwh), colX[2], currentY + 13f, boldPaint)
                canvas.drawText(String.format(Locale.US, "%.1f", item.kvarh), colX[3], currentY + 13f, textPaint)
                canvas.drawText(String.format(Locale.US, "%.1f", item.kvarhLead), colX[4], currentY + 13f, textPaint)
                canvas.drawText(String.format(Locale.US, "%.1f", item.kvah), colX[5], currentY + 13f, textPaint)
                canvas.drawText(String.format(Locale.US, "%.3f", item.powerFactor), colX[6], currentY + 13f, pfPaint)
                canvas.drawText(item.remarks.ifBlank { "-" }.take(26), colX[7], currentY + 13f, textPaint)

                currentY += rowHeight
                canvas.drawLine(leftMargin, currentY, rightMargin, currentY, linePaint)
            }

            // Bottom Signature only on Last Page
            if (pageIndex == totalPages - 1) {
                val signY = (pageHeight - 80).toFloat()
                canvas.drawLine(36f, signY + 30f, 200f, signY + 30f, linePaint)
                canvas.drawText("ग्राहकाची स्वाक्षरी (Consumer Signature)", 40f, signY + 44f, textPaint)

                canvas.drawLine((pageWidth - 210).toFloat(), signY + 30f, (pageWidth - 36).toFloat(), signY + 30f, linePaint)
                canvas.drawText("मीटर रीडर स्वाक्षरी (Meter Reader)", (pageWidth - 205).toFloat(), signY + 44f, textPaint)
            }

            // Footer note & pagination
            canvas.drawText(
                "MeterRead Pro Date-Wise Report  |  $dateRangeLabel  |  Page ${pageIndex + 1} of $totalPages",
                leftMargin,
                (pageHeight - 16).toFloat(),
                footerPaint
            )

            document.finishPage(page)
        }

        // Save file to app cache/reports directory
        val reportsDir = File(context.cacheDir, "reports")
        if (!reportsDir.exists()) {
            reportsDir.mkdirs()
        }
        val safeMeterNo = customer.meterNumber.replace("[^a-zA-Z0-9]".toRegex(), "_")
        val safePeriod = dateRangeLabel.replace("[^a-zA-Z0-9]".toRegex(), "_").take(24)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val pdfFile = File(reportsDir, "MeterReport_${safeMeterNo}_${safePeriod}_$timestamp.pdf")

        FileOutputStream(pdfFile).use { out ->
            document.writeTo(out)
        }
        document.close()

        return pdfFile
    }
}
