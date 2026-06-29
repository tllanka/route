package com.laksakanda.collector

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun buildReportXlsxBytes(settings: FactorySettings, records: List<CollectionRecord>): ByteArray {
    val routeLabel = records.firstOrNull()?.let { routeDisplayLabel(it.routeNumber, it.routeName) } ?: "All Routes"
    val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
    val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
    val collector = records.firstOrNull()?.collectorName.orEmpty()
    val reportDate = if (records.isEmpty()) "" else if (records.minOf { it.date } == records.maxOf { it.date }) records.first().date else "${records.minOf { it.date }} to ${records.maxOf { it.date }}"

    val totalGross = records.sumOf { it.grossKg }
    val totalWater = records.sumOf { it.waterDeductionKg }
    val totalBagDeduction = records.sumOf { it.bagDeductionKg }
    val totalBoxDeduction = records.sumOf { it.boxDeductionKg }
    val totalBagCount = records.sumOf { it.bagCount }
    val totalBoxCount = records.sumOf { it.boxCount }
    val totalDeduction = records.sumOf { it.deductionKg }
    val totalNet = records.sumOf { it.netKg }

    fun cell(ref: String, value: String, style: Int = 0): String =
        "<c r=\"$ref\" t=\"inlineStr\" s=\"$style\"><is><t>${xlsxEsc(value)}</t></is></c>"

    fun numCell(ref: String, value: Double, style: Int = 0): String =
        "<c r=\"$ref\" s=\"$style\"><v>${String.format(Locale.US, "%.2f", value)}</v></c>"

    fun intCell(ref: String, value: Int, style: Int = 0): String =
        "<c r=\"$ref\" s=\"$style\"><v>$value</v></c>"

    val rows = StringBuilder()

    rows.append("<row r=\"1\" ht=\"34\" customHeight=\"1\">${cell("A1", settings.name.ifBlank { "Laksakanda Tea Factory" }, 1)}</row>")
    rows.append("<row r=\"2\" ht=\"24\" customHeight=\"1\">${cell("A2", "DAILY TEA COLLECTION REPORT", 2)}</row>")
    rows.append("<row r=\"3\" ht=\"20\" customHeight=\"1\">${cell("A3", "${settings.address}   |   ${settings.phone}   |   ${settings.email}", 3)}</row>")
    rows.append("<row r=\"4\" ht=\"8\" customHeight=\"1\">${cell("A4", "", 4)}</row>")

    rows.append("<row r=\"5\" ht=\"24\" customHeight=\"1\">${cell("A5", "Route No", 5)}${cell("B5", routeNo, 6)}${cell("D5", "Route Name", 5)}${cell("E5", routeName, 6)}${cell("H5", "Collector", 5)}${cell("I5", collector, 6)}${cell("L5", "Date", 5)}${cell("M5", reportDate, 6)}</row>")
    rows.append("<row r=\"6\" ht=\"24\" customHeight=\"1\">${cell("A6", "Records", 5)}${intCell("B6", records.size, 7)}${cell("D6", "Goni Count", 5)}${intCell("E6", totalBagCount, 7)}${cell("H6", "Petti Count", 5)}${intCell("I6", totalBoxCount, 7)}${cell("L6", "Total Net kg", 5)}${numCell("M6", totalNet, 8)}</row>")
    rows.append("<row r=\"7\" ht=\"24\" customHeight=\"1\">${cell("A7", "Total Gross kg", 5)}${numCell("B7", totalGross, 8)}${cell("D7", "Total Deduction kg", 5)}${numCell("E7", totalDeduction, 8)}${cell("H7", "Water kg", 5)}${numCell("I7", totalWater, 8)}${cell("L7", "Report Type", 5)}${cell("M7", "Day Finish", 6)}</row>")
    rows.append("<row r=\"8\" ht=\"8\" customHeight=\"1\">${cell("A8", "", 4)}</row>")

    val headers = listOf(
        "Date", "Time", "Customer No", "Customer Name", "Route", "Leaf Type", "Item Mode",
        "Goni Count", "Petti Count", "Gross kg", "Wathura kg", "Goni/Petti kg", "Petti kg", "Deduction kg", "Net kg"
    )
    rows.append("<row r=\"9\" ht=\"28\" customHeight=\"1\">")
    headers.forEachIndexed { i, h -> rows.append(cell("${xlsxCol(i + 1)}9", h, 9)) }
    rows.append("</row>")

    var rIndex = 10
    records.forEachIndexed { index, r ->
        val textStyle = if (index % 2 == 0) 10 else 11
        val numStyle = if (index % 2 == 0) 12 else 13
        rows.append("<row r=\"$rIndex\" ht=\"24\" customHeight=\"1\">")
        rows.append(cell("A$rIndex", r.date, textStyle))
        rows.append(cell("B$rIndex", r.time, textStyle))
        rows.append(cell("C$rIndex", r.customerNo, textStyle))
        rows.append(cell("D$rIndex", r.customerName, textStyle))
        rows.append(cell("E$rIndex", routeDisplayLabel(r.routeNumber, r.routeName), textStyle))
        rows.append(cell("F$rIndex", r.leafType, textStyle))
        rows.append(cell("G$rIndex", r.itemMode, textStyle))
        rows.append(intCell("H$rIndex", r.bagCount, numStyle))
        rows.append(intCell("I$rIndex", r.boxCount, numStyle))
        rows.append(numCell("J$rIndex", r.grossKg, numStyle))
        rows.append(numCell("K$rIndex", r.waterDeductionKg, numStyle))
        rows.append(numCell("L$rIndex", r.bagDeductionKg, numStyle))
        rows.append(numCell("M$rIndex", r.boxDeductionKg, numStyle))
        rows.append(numCell("N$rIndex", r.deductionKg, numStyle))
        rows.append(numCell("O$rIndex", r.netKg, 14))
        rows.append("</row>")
        rIndex++
    }

    rows.append("<row r=\"$rIndex\" ht=\"28\" customHeight=\"1\">")
    rows.append(cell("A$rIndex", "TOTAL LINE", 15))
    for (col in 'B'..'G') rows.append(cell("$col$rIndex", "", 15))
    rows.append(intCell("H$rIndex", totalBagCount, 16))
    rows.append(intCell("I$rIndex", totalBoxCount, 16))
    rows.append(numCell("J$rIndex", totalGross, 16))
    rows.append(numCell("K$rIndex", totalWater, 16))
    rows.append(numCell("L$rIndex", totalBagDeduction, 16))
    rows.append(numCell("M$rIndex", totalBoxDeduction, 16))
    rows.append(numCell("N$rIndex", totalDeduction, 16))
    rows.append(numCell("O$rIndex", totalNet, 17))
    rows.append("</row>")

    val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView workbookViewId="0"><pane ySplit="9" topLeftCell="A10" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>
  <cols>
    <col min="1" max="1" width="13" customWidth="1"/>
    <col min="2" max="2" width="12" customWidth="1"/>
    <col min="3" max="3" width="14" customWidth="1"/>
    <col min="4" max="4" width="26" customWidth="1"/>
    <col min="5" max="5" width="24" customWidth="1"/>
    <col min="6" max="7" width="14" customWidth="1"/>
    <col min="8" max="9" width="12" customWidth="1"/>
    <col min="10" max="15" width="15" customWidth="1"/>
  </cols>
  <sheetData>$rows</sheetData>
  <mergeCells count="12">
    <mergeCell ref="A1:O1"/>
    <mergeCell ref="A2:O2"/>
    <mergeCell ref="A3:O3"/>
    <mergeCell ref="A4:O4"/>
    <mergeCell ref="B5:C5"/>
    <mergeCell ref="E5:G5"/>
    <mergeCell ref="I5:K5"/>
    <mergeCell ref="M5:O5"/>
    <mergeCell ref="B6:C6"/>
    <mergeCell ref="M6:O6"/>
    <mergeCell ref="M7:O7"/>
    <mergeCell ref="A$rIndex:G$rIndex"/>
  </mergeCells>
</worksheet>"""

    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putText("[Content_Types].xml", contentTypesXml())
        zip.putText("_rels/.rels", rootRelsXml())
        zip.putText("xl/workbook.xml", workbookXml())
        zip.putText("xl/_rels/workbook.xml.rels", workbookRelsXml())
        zip.putText("xl/styles.xml", stylesXml())
        zip.putText("xl/worksheets/sheet1.xml", sheetXml)
    }
    return out.toByteArray()
}

private fun ZipOutputStream.putText(path: String, text: String) {
    putNextEntry(ZipEntry(path))
    write(text.toByteArray(Charsets.UTF_8))
    closeEntry()
}

private fun xlsxEsc(v: String): String = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun xlsxCol(index: Int): String {
    var i = index
    val sb = StringBuilder()
    while (i > 0) {
        val rem = (i - 1) % 26
        sb.insert(0, ('A'.code + rem).toChar())
        i = (i - 1) / 26
    }
    return sb.toString()
}

private fun contentTypesXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

private fun rootRelsXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

private fun workbookXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Day Finish Report" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""

private fun workbookRelsXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

private fun stylesXml() = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="7">
    <font><sz val="11"/><name val="Arial"/></font>
    <font><b/><sz val="20"/><color rgb="FFFFFFFF"/><name val="Arial"/></font>
    <font><b/><sz val="13"/><color rgb="FFFFFFFF"/><name val="Arial"/></font>
    <font><sz val="10"/><color rgb="FFDFF2E6"/><name val="Arial"/></font>
    <font><b/><sz val="10"/><color rgb="FF003D25"/><name val="Arial"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Arial"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFF2CC"/><name val="Arial"/></font>
  </fonts>
  <fills count="8">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF003D25"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF006633"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEAF7EF"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDFF2E6"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFFFFFF"/><bgColor indexed="64"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF0B5D36"/><bgColor indexed="64"/></patternFill></fill>
  </fills>
  <borders count="5">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border><left style="thin"><color rgb="FF006633"/></left><right style="thin"><color rgb="FF006633"/></right><top style="thin"><color rgb="FF006633"/></top><bottom style="thin"><color rgb="FF006633"/></bottom><diagonal/></border>
    <border><left style="medium"><color rgb="FF003D25"/></left><right style="medium"><color rgb="FF003D25"/></right><top style="medium"><color rgb="FF003D25"/></top><bottom style="medium"><color rgb="FF003D25"/></bottom><diagonal/></border>
    <border><left style="thin"><color rgb="FF0B5D36"/></left><right style="thin"><color rgb="FF0B5D36"/></right><top style="thin"><color rgb="FF0B5D36"/></top><bottom style="thin"><color rgb="FF0B5D36"/></bottom><diagonal/></border>
    <border><left style="medium"><color rgb="FFFFFFFF"/></left><right style="medium"><color rgb="FFFFFFFF"/></right><top style="medium"><color rgb="FFFFFFFF"/></top><bottom style="medium"><color rgb="FFFFFFFF"/></bottom><diagonal/></border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="18">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="2" fillId="2" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="3" fillId="2" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="7" borderId="2" xfId="0" applyFill="1" applyBorder="1"/>
    <xf numFmtId="0" fontId="4" fillId="4" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="4" fillId="6" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="4" fillId="6" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="2" fontId="6" fillId="6" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="0" fontId="5" fillId="3" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="6" borderId="1" xfId="0" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="5" borderId="1" xfId="0" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="2" fontId="0" fillId="6" borderId="1" xfId="0" applyNumberFormat="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="2" fontId="0" fillId="5" borderId="1" xfId="0" applyNumberFormat="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="2" fontId="4" fillId="6" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="0" fontId="5" fillId="2" borderId="4" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="2" fontId="5" fillId="2" borderId="4" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
    <xf numFmtId="2" fontId="6" fillId="2" borderId="4" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
  </cellXfs>
  <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>"""
