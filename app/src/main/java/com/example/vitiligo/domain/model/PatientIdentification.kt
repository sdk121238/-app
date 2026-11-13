package com.example.vitiligo.domain.model

import java.security.MessageDigest

/** Display-only system number derived from the stable patient ID. */
fun patientSystemNumber(patientId: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(patientId.toByteArray(Charsets.UTF_8))
    val hex = "0123456789ABCDEF"
    return buildString {
        append("P-")
        for (byte in bytes.take(8)) {
            append(hex[(byte.toInt() ushr 4) and 15])
            append(hex[byte.toInt() and 15])
        }
    }
}

fun clinicRecordNumber(patientId: String): String = patientSystemNumber(patientId)

/** Number a single patient's lesions. Remote-only records fall back to creation order and ID. */
fun lesionOrdinals(lesions: Iterable<Lesion>): Map<String, Int> {
    val ordered = lesions.sortedWith(compareBy<Lesion> { it.createdAt }.thenBy { it.id })
    var lastOrdinal = ordered.maxOfOrNull { it.ordinal ?: 0 } ?: 0
    return ordered.associate { lesion -> lesion.id to (lesion.ordinal ?: ++lastOrdinal) }
}
