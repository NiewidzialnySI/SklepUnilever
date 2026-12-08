package shopunilever.dominik.pl.dane

import android.content.Context

import org.json.JSONArray
import org.json.JSONObject

import shopunilever.dominik.pl.firebase.ProduktNowosci
import shopunilever.dominik.pl.firebase.SnapshotNowosci
import shopunilever.dominik.pl.firebase.SerwisNowosci

object PreferencjeNowosci {

    private const val PREFS = "nowosci_cache_v1"

    private const val K_UID = "uid"
    private const val K_SNAPSHOT = "snapshot"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        )

    fun zapisz(
        context: Context,
        uid: String,
        snapshot: SnapshotNowosci
    ) {
        if (uid.isBlank()) return

        if (
            snapshot.produkty.isEmpty() ||
            snapshot.produkty.size >
                SerwisNowosci.MAX_PRODUKTOW
        ) {
            return
        }

        val json = JSONObject().apply {

            put(
                "schemaVersion",
                snapshot.schemaVersion
            )

            put("source", snapshot.source)
            put("category", snapshot.category)
            put("updatedAt", snapshot.updatedAt)

            val items = JSONArray()

            snapshot.produkty.forEach { produkt ->

                items.put(
                    JSONObject().apply {
                        put("id", produkt.id)
                        put("name", produkt.nazwa)
                        put("brand", produkt.marka)
                        put("priceText", produkt.cenaTekst)

                        if (produkt.cenaGrosze != null) {
                            put(
                                "priceMinor",
                                produkt.cenaGrosze
                            )
                        }

                        put("currency", produkt.waluta)
                        put("imageUrl", produkt.obrazUrl)
                        put("productUrl", produkt.produktUrl)

                        if (produkt.sku != null) {
                            put("sku", produkt.sku)
                        }
                        if (produkt.ean != null) {
                            put("ean", produkt.ean)
                        }
                    }
                )
            }

            put("items", items)
        }

        prefs(context)
            .edit()
            .putString(K_UID, uid)
            .putString(K_SNAPSHOT, json.toString())
            .apply()
    }

    fun odczytaj(
        context: Context,
        uid: String
    ): SnapshotNowosci? {

        if (uid.isBlank()) return null

        val p = prefs(context)

        if (p.getString(K_UID, null) != uid) {
            return null
        }

        val raw = p.getString(
            K_SNAPSHOT,
            null
        ) ?: return null

        return runCatching {

            val json = JSONObject(raw)

            val schemaVersion = json.optInt(
                "schemaVersion",
                0
            )

            if (schemaVersion != 1) {
                return@runCatching null
            }

            val arr = json.optJSONArray(
                "items"
            ) ?: return@runCatching null

            val produkty = mutableListOf<ProduktNowosci>()

            for (i in 0 until arr.length()) {

                val item = arr.optJSONObject(i)
                    ?: continue

                val nazwa = item.optString("name")
                val produkt = ProduktNowosci(
                    id = item.optString("id"),
                    nazwa = nazwa,
                    marka = shopunilever.dominik.pl.nowosci.MarkiUnilever
                        .rozpoznaj(item.optString("brand"), nazwa),
                    cenaTekst = item.optString("priceText"),
                    cenaGrosze =
                        if (item.has("priceMinor")) {
                            item.optLong("priceMinor")
                        } else {
                            null
                        },
                    waluta = item.optString(
                        "currency",
                        "PLN"
                    ),
                    obrazUrl = item.optString(
                        "imageUrl"
                    ),
                    produktUrl = item.optString(
                        "productUrl"
                    ),
                    sku = item.optString(
                        "sku"
                    ).ifBlank { null },
                    ean = item.optString("ean")
                        .ifBlank { null }
                        ?.takeIf { e ->
                            e.length in 8..18 && e.all { it.isDigit() }
                        }
                )

                if (
                    produkt.id.isNotBlank() &&
                    produkt.nazwa.isNotBlank() &&
                    SerwisNowosci.czyPoprawnyUrlProduktu(
                        produkt.produktUrl
                    )
                ) {
                    produkty.add(produkt)
                }
            }

            if (
                produkty.isEmpty() ||
                produkty.size >
                    SerwisNowosci.MAX_PRODUKTOW
            ) {
                return@runCatching null
            }

            SnapshotNowosci(
                schemaVersion = schemaVersion,
                source = json.optString(
                    "source",
                    "MAGENTO"
                ),
                category = json.optString(
                    "category",
                    "NOWOSCI"
                ),
                updatedAt = json.optLong(
                    "updatedAt",
                    0L
                ),
                produkty = produkty,
                marki = shopunilever.dominik.pl.nowosci.MarkiUnilever
                    .filtrujListe(produkty.map { it.marka })
            )

        }.getOrNull()
    }

    fun wyczysc(
        context: Context
    ) {
        prefs(context)
            .edit()
            .clear()
            .apply()
    }
}
