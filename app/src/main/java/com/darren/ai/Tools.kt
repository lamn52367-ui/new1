package com.darren.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlin.math.*

object Calc {
    fun eval(s: String): String = try {
        val v = P(s.replace('\u00d7', '*').replace('\u00f7', '/').replace(" ", "")).run()
        if (v == v.toLong().toDouble() && abs(v) < 1e15) v.toLong().toString() else "%.10g".format(v).trimEnd('0').trimEnd('.')
    } catch (e: Exception) { "Error" }

    private class P(val s: String) {
        var i = 0
        fun run(): Double { val v = expr(); if (i != s.length) error("x"); return v }
        fun expr(): Double { var v = term(); while (i < s.length && (s[i] == '+' || s[i] == '-')) { val o = s[i++]; val r = term(); v = if (o == '+') v + r else v - r }; return v }
        fun term(): Double { var v = fac(); while (i < s.length && (s[i] == '*' || s[i] == '/' || s[i] == '%')) { val o = s[i++]; val r = fac(); v = when (o) { '*' -> v * r; '/' -> v / r; else -> v % r } }; return v }
        fun fac(): Double { if (i < s.length && s[i] == '-') { i++; return -fac() }; val b = atom(); if (i < s.length && s[i] == '^') { i++; return b.pow(fac()) }; return b }
        fun atom(): Double {
            if (s[i] == '(') { i++; val v = expr(); if (s[i++] != ')') error("x"); return v }
            if (s[i].isLetter()) {
                val st = i; while (i < s.length && s[i].isLetter()) i++
                val f = s.substring(st, i); if (f == "pi") return PI
                if (s[i++] != '(') error("x"); val a = expr(); i++
                return when (f) { "sqrt" -> sqrt(a); "sin" -> sin(a); "cos" -> cos(a); "tan" -> tan(a); "log" -> log10(a); "ln" -> ln(a); else -> error("x") }
            }
            val st = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(st, i).toDouble()
        }
    }
}

object Docs {
    fun read(c: Context, uri: Uri): Pair<String, String> {
        var name = "document"
        c.contentResolver.query(uri, null, null, null, null)?.use { if (it.moveToFirst()) { val ix = it.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (ix >= 0) name = it.getString(ix) } }
        val mime = c.contentResolver.getType(uri) ?: ""
        val text = if (mime.contains("pdf") || name.endsWith(".pdf", true)) {
            PDFBoxResourceLoader.init(c)
            c.contentResolver.openInputStream(uri)!!.use { PDDocument.load(it).use { d -> PDFTextStripper().getText(d) } }
        } else c.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        return name to text.trim()
    }
}
