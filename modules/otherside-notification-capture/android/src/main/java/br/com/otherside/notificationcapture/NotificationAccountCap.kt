package br.com.otherside.notificationcapture

import org.json.JSONArray

/** Teto do histórico local: 200 mensagens preservadas por conta (WhatsApp e Business). */
internal object NotificationAccountCap {
  const val MAX_PER_ACCOUNT = 200

  data class CapResult(
    val kept: JSONArray,
    val evicted: List<CapturedNotification>,
  )

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  fun cap(records: JSONArray, maxPerAccount: Int = MAX_PER_ACCOUNT): JSONArray =
    capWithEviction(records, maxPerAccount).kept

  fun capWithEviction(records: JSONArray, maxPerAccount: Int = MAX_PER_ACCOUNT): CapResult {
    val counts = HashMap<String, Int>()
    val kept = JSONArray()
    val evicted = ArrayList<CapturedNotification>()
    for (index in 0 until records.length()) {
      val record = records.optJSONObject(index) ?: continue
      val account = accountOf(record.optString("packageName"))
      val countsTowardCap = WhatsAppSystemNotice.countsInCap(record)
      val used = counts[account] ?: 0
      if (countsTowardCap && used >= maxPerAccount) {
        evicted.add(CapturedNotification.fromJson(record))
        continue
      }
      if (countsTowardCap) counts[account] = used + 1
      kept.put(record)
    }
    return CapResult(kept, evicted)
  }
}
