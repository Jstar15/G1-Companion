package com.jstar.g1companion.navigate

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lightweight, privacy-scoped AccessibilityService (restricted strictly to com.google.android.apps.maps)
 * that reads the user's chosen destination directly from Google Maps' route/directions UI so the
 * G1 mini-map can draw the full multi-road route via free OpenStreetMap/OSRM with zero API keys
 * and zero re-typing.
 */
class GoogleMapsAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "G1MapsAccessibility"
        private const val MAPS_PKG = "com.google.android.apps.maps"

        /** Scans without a destination before the published one is forgotten (~1.4 s). */
        private const val DEST_CLEAR_MISSES = 3

        private val IGNORE_LABELS = setOf(
            "your location", "choose destination", "choose start location", "search here",
            "start", "steps", "preview", "share", "save", "directions", "mute", "recenter",
            "re-center", "exit", "overview", "add stop", "options", "car", "walk", "transit",
            "bike", "drive", "walking", "driving", "cycling", "fastest route", "best route"
        )

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = ComponentName(context, GoogleMapsAccessibilityService::class.java)
            // The settings string may store either form depending on the OEM; the short form was
            // the one some devices actually write.
            return enabled.contains(component.flattenToString(), ignoreCase = true) ||
                enabled.contains(component.flattenToShortString(), ignoreCase = true)
        }

        fun openSettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    @Volatile private var lastPublishedDest: String? = null
    @Volatile private var lastScanMs: Long = 0L

    /** Consecutive scans without a destination, used to tell "navigation ended" from a redraw. */
    private var destMisses = 0

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() != MAPS_PKG) return
        val now = System.currentTimeMillis()
        if (now - lastScanMs < 450L) return
        lastScanMs = now

        val root = rootInActiveWindow ?: return
        try {
            val dest = extractDestination(root)
            if (!dest.isNullOrBlank()) {
                destMisses = 0
                if (!dest.equals(lastPublishedDest, ignoreCase = true)) {
                    lastPublishedDest = dest
                    Log.i(TAG, "Detected Google Maps destination: '$dest'")
                    GoogleMapsNavBus.publishDestination(dest)
                }
            } else if (lastPublishedDest != null) {
                // Navigation ended (or the tree no longer shows a destination). Clear it after a few
                // consecutive misses so a transient redraw does not re-publish, and the SAME
                // destination can be published again on the next trip. It used to stay set forever,
                // so a second trip to the same place never reached the HUD.
                destMisses++
                if (destMisses >= DEST_CLEAR_MISSES) {
                    lastPublishedDest = null
                    destMisses = 0
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Maps tree scan skipped: ${e.message}")
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    override fun onInterrupt() {}

    /**
     * Scans Google Maps' Directions / Route Preview UI tree for the destination field.
     * Supports both resource-id matching (directions_endpoint_textbox) and structural
     * matching ("Your location" followed by the destination textbox).
     */
    private fun extractDestination(root: AccessibilityNodeInfo): String? {
        val texts = ArrayList<Pair<String, String>>(64) // (viewId, text)
        collectNodes(root, texts, maxNodes = 120)

        // 1. Direct Google Maps Directions destination box view-ID match
        val endpointBoxes = texts.filter { (id, txt) ->
            (id.contains("directions_endpoint", ignoreCase = true) ||
                id.contains("destination", ignoreCase = true)) &&
                isValidDestinationText(txt)
        }
        if (endpointBoxes.isNotEmpty()) {
            // In Directions view, box 0 is Origin ("Your location") and the last box is Destination
            return endpointBoxes.last().second
        }

        // 2. Structural fallback: find "Your location" then take the next valid place name right after it
        val originIdx = texts.indexOfFirst { (_, txt) ->
            txt.equals("Your location", ignoreCase = true) ||
                txt.startsWith("Your location", ignoreCase = true)
        }
        if (originIdx >= 0) {
            for (i in (originIdx + 1) until minOf(texts.size, originIdx + 6)) {
                val cand = texts[i].second
                if (isValidDestinationText(cand)) return cand
            }
        }
        return null
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<Pair<String, String>>,
        maxNodes: Int
    ) {
        if (out.size >= maxNodes) return
        val id = node.viewIdResourceName.orEmpty()
        val txt = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim()
        if (txt.isNotEmpty()) {
            out.add(id to txt)
        }
        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i) ?: continue
            try {
                collectNodes(child, out, maxNodes)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }

    private fun isValidDestinationText(raw: String): Boolean {
        val s = raw.trim()
        if (s.length !in 3..80) return false
        val lower = s.lowercase()
        if (lower in IGNORE_LABELS) return false
        // Reject pure distances, ETAs, or turn instructions
        if (Regex("""^\d+(\.\d+)?\s*(min|hr|h|m|km|mi|ft|yd|yds)\b.*""", RegexOption.IGNORE_CASE).matches(s)) return false
        if (lower.startsWith("arrive ") || lower.startsWith("turn ") || lower.startsWith("walk ") || lower.startsWith("head ")) return false
        if (s.contains("·") && (lower.contains("min") || lower.contains("km") || lower.contains("mi"))) return false
        return true
    }
}
