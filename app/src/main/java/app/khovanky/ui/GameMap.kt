package app.khovanky.ui

import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.khovanky.data.Ping
import app.khovanky.data.Zone
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon

const val COLOR_HIDER = 0xFF2E7D32.toInt()
const val COLOR_SEEKER = 0xFFC62828.toInt()
const val COLOR_ME = 0xFF1565C0.toInt()

data class MapPin(val ping: Ping, val color: Int, val label: String)

/** OpenStreetMap with the zone circle, my position and the latest known pin of other players. */
@Composable
fun GameMap(
    zone: Zone?,
    me: Pair<Double, Double>?,
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val centered = remember { mutableStateOf(false) }
    val mapView = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(17.0)
        }
    }
    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }
    AndroidView(factory = { mapView }, modifier = modifier) { mv ->
        mv.overlays.clear()
        zone?.let { z ->
            val circle = Polygon(mv).apply {
                points = Polygon.pointsAsCircle(GeoPoint(z.lat, z.lng), z.radiusM.toDouble())
                fillPaint.color = 0x221565C0
                outlinePaint.color = COLOR_ME
                outlinePaint.strokeWidth = 5f
                setOnClickListener { _, _, _ -> false }
            }
            mv.overlays.add(circle)
            if (!centered.value) {
                mv.controller.setCenter(GeoPoint(z.lat, z.lng))
                centered.value = true
            }
        }
        pins.forEach { pin ->
            mv.overlays.add(
                Marker(mv).apply {
                    position = GeoPoint(pin.ping.lat, pin.ping.lng)
                    icon = dot(pin.color, 44)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = pin.label
                },
            )
        }
        me?.let { (lat, lng) ->
            mv.overlays.add(
                Marker(mv).apply {
                    position = GeoPoint(lat, lng)
                    icon = dot(COLOR_ME, 36)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = "Я"
                },
            )
        }
        mv.invalidate()
    }
}

private fun dot(color: Int, size: Int) = ShapeDrawable(OvalShape()).apply {
    intrinsicWidth = size
    intrinsicHeight = size
    paint.color = color
}
