package com.jstar.g1companion.dashboard

import android.util.Log
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

enum class StockWatchlist(val label: String, val symbols: List<String>) {
    MIX("Mix (All)", listOf("NVDA", "AAPL", "TSLA", "^GSPC", "^FTSE", "BTC-USD")),
    TECH("Tech Giants", listOf("NVDA", "AAPL", "MSFT", "GOOGL", "TSLA", "META")),
    INDICES("Market Indices", listOf("^GSPC", "^IXIC", "^FTSE", "^DJI", "GC=F")),
    CRYPTO("Crypto", listOf("BTC-USD", "ETH-USD", "SOL-USD"))
}

data class StockQuote(
    val symbol: String,
    val displayName: String,
    val price: Double,
    val change: Double,
    val changePercent: Double,
    val currency: String = "USD"
) {
    fun quickNoteTitle(index: Int, total: Int): String =
        "$displayName [${index + 1}/${total.coerceAtLeast(1)}]"

    fun quickNoteBody(): String {
        val sym = when (currency.uppercase(Locale.US)) {
            "USD" -> "$"
            "GBP" -> "£"
            "EUR" -> "€"
            "THB" -> "฿"
            else -> ""
        }
        val priceStr = if (price >= 1000.0) String.format(Locale.US, "%,.2f", price)
        else String.format(Locale.US, "%.2f", price)
        val sign = if (change >= 0.0) "+" else ""
        val pctStr = String.format(Locale.US, "%s%.2f%%", sign, changePercent)
        val chgStr = String.format(Locale.US, "%s%.2f", sign, change)
        return "$sym$priceStr  $pctStr ($chgStr)"
    }
}

/**
 * Fetches live stock/index/crypto quotes from Yahoo Finance's public chart endpoint (free, no
 * API key), caches them for 5 minutes, and rotates through them for the G1 Dashboard `0x1E` panel.
 */
class DashboardStocksService {
    companion object {
        private const val TAG = "DashboardStocks"
        private const val CACHE_TTL_MS = 5 * 60 * 1000L

        internal fun friendlySymbol(symbol: String): String = when (symbol) {
            "^GSPC" -> "S&P 500"
            "^IXIC" -> "NASDAQ"
            "^FTSE" -> "FTSE 100"
            "^DJI" -> "DOW"
            "GC=F" -> "GOLD"
            "BTC-USD" -> "BTC"
            "ETH-USD" -> "ETH"
            "SOL-USD" -> "SOL"
            else -> symbol
        }

        internal fun parseYahooChart(json: String, fallbackSymbol: String): StockQuote? {
            return try {
                val root = JSONObject(json)
                val results = root.getJSONObject("chart").getJSONArray("result")
                if (results.length() == 0) return null
                val meta = results.getJSONObject(0).getJSONObject("meta")
                val symbol = meta.optString("symbol", fallbackSymbol).ifBlank { fallbackSymbol }
                val price = meta.getDouble("regularMarketPrice")
                val prevClose = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", price))
                val change = price - prevClose
                val pct = if (prevClose != 0.0) (change / prevClose) * 100.0 else 0.0
                val currency = meta.optString("currency", "USD").ifBlank { "USD" }
                StockQuote(
                    symbol = symbol,
                    displayName = friendlySymbol(symbol),
                    price = price,
                    change = change,
                    changePercent = pct,
                    currency = currency
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse Yahoo chart for $fallbackSymbol: ${e.message}")
                null
            }
        }
    }

    data class RotatedQuote(
        val quote: StockQuote,
        val index: Int,
        val total: Int
    )

    private val client by lazy { G1HttpClient.client(connectSec = 6, readSec = 10) }
    private val cacheLock = Any()
    private var cachedList: StockWatchlist? = null
    private var cachedQuotes: List<StockQuote> = emptyList()
    private var cachedAtMs: Long = 0L
    private var nextIndex: Int = 0

    fun peekCurrent(): RotatedQuote? = synchronized(cacheLock) {
        if (cachedQuotes.isEmpty()) return null
        val idx = ((nextIndex - 1).coerceAtLeast(0)) % cachedQuotes.size
        RotatedQuote(cachedQuotes[idx], idx, cachedQuotes.size)
    }

    fun isCacheStale(watchlist: StockWatchlist): Boolean = synchronized(cacheLock) {
        cachedList != watchlist || cachedQuotes.isEmpty() || (System.currentTimeMillis() - cachedAtMs) > CACHE_TTL_MS
    }

    fun nextCached(watchlist: StockWatchlist): RotatedQuote? = synchronized(cacheLock) {
        if (cachedList != watchlist || cachedQuotes.isEmpty()) return null
        val idx = nextIndex % cachedQuotes.size
        nextIndex = (idx + 1) % cachedQuotes.size
        RotatedQuote(cachedQuotes[idx], idx, cachedQuotes.size)
    }

    suspend fun refresh(watchlist: StockWatchlist, force: Boolean = false): List<StockQuote> {
        if (!force && !isCacheStale(watchlist)) {
            return synchronized(cacheLock) { cachedQuotes }
        }
        val fresh = withContext(Dispatchers.IO) {
            watchlist.symbols.mapNotNull { fetchSingle(it) }
        }
        if (fresh.isNotEmpty()) {
            synchronized(cacheLock) {
                cachedList = watchlist
                cachedQuotes = fresh
                cachedAtMs = System.currentTimeMillis()
                nextIndex = 0
            }
            Log.i(TAG, "Cached ${fresh.size} quotes for ${watchlist.label}")
            return fresh
        }
        return synchronized(cacheLock) { cachedQuotes }
    }

    suspend fun nextQuote(watchlist: StockWatchlist, forceRefresh: Boolean = false): RotatedQuote? {
        if (forceRefresh) {
            refresh(watchlist, force = true)
        }
        nextCached(watchlist)?.let { return it }
        refresh(watchlist, force = true)
        return nextCached(watchlist)
    }

    private fun fetchSingle(symbol: String): StockQuote? {
        return try {
            val encoded = URLEncoder.encode(symbol, "UTF-8")
            val url = "https://query1.finance.yahoo.com/v8/finance/chart/$encoded?interval=1d&range=2d"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android 16; Mobile) G1Companion/2.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Yahoo HTTP ${resp.code} for $symbol")
                    return null
                }
                parseYahooChart(resp.body?.string().orEmpty(), symbol)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Stock fetch failed for $symbol: ${e.message}")
            null
        }
    }
}
