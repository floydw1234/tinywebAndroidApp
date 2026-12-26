package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size

@Composable
internal fun LocationSection(vm: AppViewModel, s: UiState) {
    val fam = s.families.getOrNull(s.activeFamily) ?: return
    val mode = fam.locationMode
    var pendingMode by remember { mutableStateOf<String?>(null) }
    val bgLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> val m = pendingMode; pendingMode = null; if (granted && m != null) vm.location.setLocationMode(m) else vm.location.onLocationPermissionDenied() }
    val fgLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val m = pendingMode
        val granted = results[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
        when {
            !granted || m == null -> { pendingMode = null; vm.location.onLocationPermissionDenied() }
            m == LocationModes.ALWAYS && !vm.location.hasBackgroundLocation() -> bgLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else -> { pendingMode = null; vm.location.setLocationMode(m) }
        }
    }
    fun choose(m: String) {
        when {
            m == LocationModes.OFF -> vm.location.setLocationMode(m)
            !vm.location.hasFineLocation() -> { pendingMode = m; fgLauncher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) }
            m == LocationModes.ALWAYS && !vm.location.hasBackgroundLocation() -> { pendingMode = m; bgLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            else -> vm.location.setLocationMode(m)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Location", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Share where you are with your family, so you can meet up and coordinate. Only people in this family can see it, only while sharing is on, and there is no history — just where you are now.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf(
            LocationModes.OFF to ("Off" to "You do not share your location with this family."),
            LocationModes.WHILE_USING to ("While using" to "Share while TinyWeb is open on this phone."),
            LocationModes.ALWAYS to ("Always" to "Share even when TinyWeb is in the background. A note in your notifications shows while it is on."),
        ).forEach { (m, labelDesc) ->
            Row(Modifier.fillMaxWidth()) {
                RadioButton(selected = mode == m, onClick = { choose(m) })
                Column {
                    Text(labelDesc.first, fontWeight = FontWeight.SemiBold)
                    Text(labelDesc.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(if (fam.locationPrecise) "Precise" else "Approximate", fontWeight = FontWeight.SemiBold)
                Text(
                    if (fam.locationPrecise) "Your family sees your location as exactly as this phone knows it."
                    else "Your location is rounded to about a kilometre on this phone before it is sent. Your exact location never leaves this phone.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = fam.locationPrecise, onCheckedChange = { vm.location.setLocationPrecise(it) }, enabled = mode != LocationModes.OFF)
        }
        if (mode != LocationModes.OFF && !vm.location.hasFineLocation()) {
            Text("Location sharing is on here, but this phone has not allowed TinyWeb to use your location, so nothing is being shared. Open Settings, tap Apps, TinyWeb, Permissions, Location, and allow it.", color = MaterialTheme.colorScheme.error)
        }
        s.locationMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
internal fun FamilyMapScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val names = remember(s.members) { s.members.associate { it.pubkeyHex.lowercase() to it.username } }
    var selectedHex by remember(s.mapFocusMemberHex, s.locations.size) {
        mutableStateOf(s.mapFocusMemberHex ?: s.locations.firstOrNull()?.memberHex)
    }
    val selected = s.locations.firstOrNull { it.memberHex.equals(selectedHex, ignoreCase = true) }
    val selectedMember = s.members.firstOrNull { it.pubkeyHex.equals(selectedHex, ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { vm.openKitchen() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Family map", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.location.loadLocations() }, enabled = !s.busy) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (s.locations.isEmpty()) {
            Text("Nobody is sharing their location right now. When someone in the family turns sharing on, they will appear here.")
        } else {
            // OpenStreetMap tiles via osmdroid: open source, no API key needed.
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    org.osmdroid.config.Configuration.getInstance().userAgentValue = ctx.packageName
                    org.osmdroid.views.MapView(ctx).apply {
                        clipToOutline = true
                        outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                        setTileSource(org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        controller.setZoom(13.0)
                    }
                },
                update = { map ->
                    map.overlays.clear()
                    for (row in s.locations) {
                        val name = names[row.memberHex.lowercase()] ?: "Family member"
                        val marker = org.osmdroid.views.overlay.Marker(map)
                        marker.position = org.osmdroid.util.GeoPoint(row.latitude, row.longitude)
                        marker.title = name
                        marker.snippet = "Updated ${freshnessText(row.updatedAt, System.currentTimeMillis() / 1000)}"
                        marker.setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_BOTTOM)
                        marker.setOnMarkerClickListener { m, mv ->
                            selectedHex = row.memberHex; m.showInfoWindow(); mv.controller.animateTo(m.position); true
                        }
                        map.overlays.add(marker)
                        if (row.memberHex.equals(selectedHex, ignoreCase = true)) {
                            map.controller.setCenter(marker.position)
                        }
                    }
                    if (s.mapFocusMemberHex == null && selectedHex == null) s.locations.firstOrNull()?.let {
                        map.controller.setCenter(org.osmdroid.util.GeoPoint(it.latitude, it.longitude))
                    }
                    map.invalidate()
                },
                // osmdroid scrolls by moving its canvas and draws whatever
                // tiles fall outside its own rectangle; nothing in Compose
                // clips a View, so without this the map paints over the
                // header above it. Clip it to its own (rounded) box.
                modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)),
            )
            if (selected != null) {
                val name = selectedMember?.username ?: names[selected.memberHex.lowercase()] ?: "Family member"
                val place = s.placeNames[selected.memberHex.lowercase()]
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Text(place ?: "%.4f, %.4f".format(selected.latitude, selected.longitude))
                    Text("Updated ${freshnessText(selected.updatedAt, System.currentTimeMillis() / 1000)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                if (selectedMember != null) {
                    Button(onClick = { vm.enterBedroom(selectedMember) }, modifier = Modifier.fillMaxWidth()) { IconText(Icons.Filled.DoorFront, "Open ${selectedMember.username}'s room") }
                }
            } else {
                Text("Tap a pin to see who it is.")
            }
        }
    }
}
