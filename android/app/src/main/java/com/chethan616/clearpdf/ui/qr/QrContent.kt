package com.chethan616.clearpdf.ui.qr

import android.net.Uri
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.home.ContactQr
import java.net.URI
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal enum class QrType(val title: Int, vararg val fields: Int) {
    Link(R.string.qr_link, R.string.qr_url),
    Text(R.string.qr_text, R.string.qr_message),
    Contact(R.string.qr_contact, R.string.common_your_name, R.string.my_qr_phone, R.string.sign_section_email, R.string.my_qr_link),
    Wifi(R.string.qr_wifi, R.string.qr_network, R.string.qr_password),
    Email(R.string.qr_email, R.string.sign_section_email, R.string.qr_subject),
    Phone(R.string.qr_phone, R.string.my_qr_phone),
    Sms(R.string.qr_sms, R.string.my_qr_phone, R.string.qr_message),
    Location(R.string.qr_location, R.string.qr_lat, R.string.qr_lon),
    Event(R.string.qr_event, R.string.qr_event_name, R.string.qr_start, R.string.qr_end, R.string.qr_place);

    fun encode(values: List<String>, security: String = "WPA"): String {
        val first = values.first().trim()
        require(first.isNotEmpty())
        fun phone(): String = first.filterNot { it in " ()-" }.also { require(it.matches(Regex("\\+?[0-9]{2,15}"))) }
        fun wifi(s: String) = s.flatMap { if (it in "\\\":;,") listOf('\\', it) else listOf(it) }.joinToString("")
        fun calendar(s: String) = s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;")
            .replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n")
        return when (this) {
            Link -> first.also { val uri = URI(it); require(uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()) }
            Text -> values.first()
            Contact -> ContactQr(first, values[1].trim(), values[2].trim(), values[3].trim()).vCard()
            Wifi -> {
                require(security in listOf("WPA", "WEP", "nopass"))
                require(security == "nopass" || values[1].isNotEmpty())
                "WIFI:T:$security;S:${wifi(values[0])};" + (if (security == "nopass") "" else "P:${wifi(values[1])};") + ";"
            }
            Email -> {
                require(android.util.Patterns.EMAIL_ADDRESS.matcher(first).matches())
                "mailto:${Uri.encode(first, "@")}" + if (values[1].isBlank()) "" else "?subject=${Uri.encode(values[1])}"
            }
            Phone -> "tel:${phone()}"
            Sms -> "sms:${phone()}" + if (values[1].isEmpty()) "" else "?body=${Uri.encode(values[1])}"
            Location -> {
                val lat = first.toDouble()
                val lon = values[1].trim().toDouble()
                require(lat in -90.0..90.0 && lon in -180.0..180.0)
                "geo:$lat,$lon"
            }
            Event -> {
                val start = LocalDateTime.parse(values[1].trim().replace(' ', 'T'))
                val end = LocalDateTime.parse(values[2].trim().replace(' ', 'T'))
                require(end > start)
                val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", java.util.Locale.ROOT)
                listOf("BEGIN:VEVENT", "SUMMARY:${calendar(first)}", "DTSTART:${fmt.format(start)}",
                    "DTEND:${fmt.format(end)}", "LOCATION:${calendar(values[3])}", "END:VEVENT").joinToString("\r\n")
            }
        }
    }
}
