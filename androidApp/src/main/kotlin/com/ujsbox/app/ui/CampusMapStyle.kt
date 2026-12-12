package com.ujsbox.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.ujsbox.app.design.UjsSemanticColors
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.VectorSource
import java.util.Locale

internal const val CAMPUS_CLOSURES = "campus-closures"
private const val CAMPUS_GROUND = "campus-ground"
private const val WORLD = "openfreemap"

/** The campus is a local, standalone map. Outside context must never block its first frame. */
internal class CampusMapStyle(private val colors: ColorScheme, private val semantic: UjsSemanticColors) {
    private fun Color.hex() = String.format(Locale.ROOT, "#%06x", toArgb() and 0xffffff)
    private val ground = semantic.mapPlaceholderBackground
    private val road = lerp(colors.surface, colors.onSurface, if (colors.surface.luminance() < 0.5f) 0.32f else 0f)
    private val edge = lerp(ground, colors.onSurface, 0.32f)
    private val building = lerp(ground, colors.onSurface, 0.14f)
    private val green = semantic.mapPark
    private val sport = lerp(green, semantic.onSuccessContainer, 0.20f)
    private val water = semantic.mapWater
    private val text = colors.onSurface.hex()

    fun json(): String {
        // Zoom stops are in MapLibre style pixels. Match the 14.15 campus overview,
        // not the much later service-road thresholds of a city-scale map.
        fun fill(id: String, kind: String, color: Color, outline: Color = color) = """
            {"id":"$id","type":"fill","source":"campus","filter":["==","kind","$kind"],
             "paint":{"fill-color":"${color.hex()}","fill-outline-color":"${outline.hex()}"}}"""
        fun line(id: String, kind: String, color: Color, near: Double, far: Double, min: Double = 13.0) = """
            {"id":"$id","type":"line","source":"campus","filter":["==","kind","$kind"],"minzoom":$min,
             "layout":{"line-cap":"round","line-join":"round"},
             "paint":{"line-color":"${color.hex()}","line-width":["interpolate",["exponential",1.35],["zoom"],14,$near,19,$far]}}"""
        val displayName = """["case",["==",["get","approximate"],true],["concat","约·",["get","name"]],["get","name"]]"""
        fun roads(rank: Int, min: Double) = """
         {"id":"campus-road-labels-$rank","type":"symbol","source":"campus","minzoom":$min,
          "filter":["all",["==","rank",$rank],["in","kind","road","street","path"],["!=","name",""]],
          "layout":{"symbol-placement":"line","symbol-spacing":160,"text-field":$displayName,"text-size":11,"text-offset":[0,0.8],
             "text-font":["Noto Sans Regular"],"text-padding":2},
          "paint":{"text-color":"$text","text-halo-color":"${road.hex()}","text-halo-width":1.5}}
        """
        fun labels(rank: Int, min: Double, size: Int) = """
            {"id":"campus-names-$rank","type":"symbol","source":"campus","minzoom":$min,
             "filter":["all",["==","rank",$rank],["!=","name",""],["!in","kind","campus","road","street","path"]],
             "layout":{"text-field":$displayName,
             "text-font":["Noto Sans Regular"],"text-size":$size,"text-padding":4,"text-max-width":8,
             "text-variable-anchor":["bottom","top","left","right"],"text-radial-offset":0.65},
             "paint":{"text-color":"$text","text-halo-color":"${colors.surface.hex()}","text-halo-width":1.5}}"""
        return """
        {"version":8,"glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
         "sources":{"campus":{"type":"geojson","data":"asset://campus.geojson","maxzoom":19,"tolerance":0.1,
           "attribution":"<a href='https://www.openstreetmap.org/copyright'>© OpenStreetMap contributors · ODbL</a>"}},
         "layers":[
         {"id":"background","type":"background","paint":{"background-color":"${colors.surfaceContainerLow.hex()}"}},
         ${fill(CAMPUS_GROUND, "campus", ground, edge)},
         ${fill("garden", "green", green)},
         ${fill("field", "sport", sport, edge)},
         ${fill("lake", "water", water)},
         ${line("walk", "path", road, 1.0, 4.0, 15.0)},
         ${fill("buildings", "building", building, edge)},
         ${fill("dorms", "dorm", lerp(building, colors.secondaryContainer, 0.6f), edge)},
         ${fill("canteens", "dining", semantic.warningContainer, edge)},
         ${line("side-edges", "street", edge, 2.0, 10.0)},
         ${line("main-edges", "road", edge, 4.0, 18.0)},
         ${line("side-roads", "street", road, 1.0, 8.0)},
         ${line("main-roads", "road", road, 2.5, 15.0)},
         {"id":"$CAMPUS_CLOSURES","type":"line","source":"campus","filter":["==","status","closed"],
          "paint":{"line-color":"${colors.error.hex()}","line-width":3,"line-dasharray":[2,2]}},
         {"id":"places","type":"circle","source":"campus","minzoom":15,"filter":["in","kind","poi","gate"],
          "paint":{"circle-radius":2.5,"circle-color":"${colors.tertiary.hex()}","circle-stroke-width":1,"circle-stroke-color":"${road.hex()}"}},
         ${labels(3, 16.3, 12)}, ${labels(2, 15.1, 12)}, ${labels(1, 13.8, 13)},
         ${roads(3, 16.3)}, ${roads(2, 15.1)}, ${roads(1, 13.8)}
         ]}
        """.trimIndent()
    }

    fun addSurroundings(style: Style) {
        // Only muted, unlabelled context underneath the opaque campus. No stale duplicate
        // street names or buildings inside the boundary, even if a public tile changes.
        style.addSource(VectorSource(WORLD, "https://tiles.openfreemap.org/planet"))
        for ((layer, tint) in listOf("water" to water, "building" to building)) {
            style.addLayerBelow(FillLayer("outside-$layer", WORLD).withSourceLayer(layer)
                .withProperties(PropertyFactory.fillColor(tint.toArgb()), PropertyFactory.fillOpacity(0.45f)), CAMPUS_GROUND)
        }
        style.addLayerBelow(LineLayer("outside-roads", WORLD).withSourceLayer("transportation")
            .withFilter(Expression.neq(Expression.get("class"), "path"))
            .withProperties(PropertyFactory.lineColor(edge.toArgb()), PropertyFactory.lineWidth(2f),
                PropertyFactory.lineOpacity(0.5f)), CAMPUS_GROUND)
    }
}
