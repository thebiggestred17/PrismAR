package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ArtemisClientInfo
import com.example.model.VncConnectionMode
import com.example.model.VncProfile
import com.example.model.WebRtcSignalingMode
import com.example.model.WindowKind
import com.example.ui.theme.DeepSpaceSurface
import com.example.ui.theme.ElevatedGlassSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HudAmber
import com.example.ui.theme.HudPhosphorGreen
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.OpticalTeal
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VncLauncherSheet(
  savedProfiles: List<VncProfile>,
  installedArtemis: ArtemisClientInfo?,
  onDismiss: () -> Unit,
  onLaunchDirectVnc: (label: String, host: String, port: Int, pass: String, save: Boolean, username: String) -> Unit,
  onLaunchApolloArtemis: (label: String, host: String, httpPort: Int, webPort: Int, user: String, pass: String, save: Boolean) -> Unit,
  onLaunchApolloWebUi: (label: String, host: String, webPort: Int, user: String, pass: String, save: Boolean) -> Unit,
  onLaunchArtemisApp: () -> Unit,
  onLaunchWebRtcStream: (
    label: String,
    signalingUrl: String,
    signalingMode: WebRtcSignalingMode,
    stunUrl: String,
    turnUrl: String,
    turnUser: String,
    turnPass: String,
    authToken: String,
    preferredCodec: String,
    forceRelay: Boolean,
    createOffer: Boolean,
    allowSelfSignedLanTls: Boolean,
    save: Boolean,
  ) -> Unit,
  onLaunchWebUrl: (label: String, url: String, isVncWeb: Boolean, save: Boolean) -> Unit,
  onLaunchLocalDemoVnc: () -> Unit,
  onLaunchWidget: (WindowKind) -> Unit,
  onOpenProfile: (VncProfile) -> Unit,
  onDeleteProfile: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedTab by remember { mutableIntStateOf(0) }

  // Direct TigerVNC / RFB inputs
  var vncHost by remember { mutableStateOf("") }
  var vncPort by remember { mutableStateOf("5900") }
  var vncUsername by remember { mutableStateOf("") }
  var vncPassword by remember { mutableStateOf("") }
  var vncLabel by remember { mutableStateOf("") }
  var saveVncBookmark by remember { mutableStateOf(true) }

  // Apollo (Sunshine fork) & Artemis inputs
  var apolloHost by remember { mutableStateOf("") }
  var apolloWebPort by remember { mutableStateOf("47990") }
  var apolloHttpPort by remember { mutableStateOf("47989") }
  var apolloLabel by remember { mutableStateOf("") }
  var apolloAdminUser by remember { mutableStateOf("") }
  var apolloAdminPass by remember { mutableStateOf("") }
  var saveApolloBookmark by remember { mutableStateOf(true) }

  // Native WebRTC (WebSocket / WHEP / Manual SDP + ICE/TURN + DataChannel HID)
  var rtcSignalingMode by remember { mutableStateOf(WebRtcSignalingMode.WEBSOCKET) }
  var rtcUrl by remember { mutableStateOf("wss://") }
  var rtcLabel by remember { mutableStateOf("") }
  var rtcAuthToken by remember { mutableStateOf("") }
  var rtcStunUrl by remember { mutableStateOf("stun:stun.l.google.com:19302") }
  var rtcTurnUrl by remember { mutableStateOf("") }
  var rtcTurnUser by remember { mutableStateOf("") }
  var rtcTurnPass by remember { mutableStateOf("") }
  var rtcCodec by remember { mutableStateOf("H264") }
  var rtcForceRelay by remember { mutableStateOf(false) }
  var rtcCreateOffer by remember { mutableStateOf(true) }
  var rtcTrustLanTls by remember { mutableStateOf(true) }
  var saveRtcBookmark by remember { mutableStateOf(true) }

  // Web VNC / Browser URL inputs
  var webUrl by remember { mutableStateOf("http://") }
  var webLabel by remember { mutableStateOf("") }
  var treatAsWebVnc by remember { mutableStateOf(true) }
  var saveWebBookmark by remember { mutableStateOf(true) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = DeepSpaceSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Hero Banner Card
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(14.dp))
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_spatial_banner),
          contentDescription = "Spatial VNC, Apollo and Artemis Studio",
          contentScale = ContentScale.Crop,
          modifier = Modifier.matchParentSize(),
        )
        Box(
          modifier =
            Modifier
              .matchParentSize()
              .background(
                Brush.horizontalGradient(
                  colors = listOf(ObsidianVoid.copy(alpha = 0.88f), Color.Transparent)
                )
              )
              .padding(16.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          Column {
            Text(
              text = "Spatial Stream Studio",
              style = MaterialTheme.typography.headlineSmall,
              color = TextPrimary,
            )
            Text(
              text = "WebRTC, Apollo, TigerVNC & Spatial Windows",
              style = MaterialTheme.typography.bodySmall,
              color = OpticalCyan,
            )
          }
        }
      }

      // Built-in Local RFB Workstation Quick Launch
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = OpticalTeal.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, OpticalTeal.copy(alpha = 0.45f)),
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
              onLaunchLocalDemoVnc()
              onDismiss()
            }
            .testTag("launch_local_demo_vnc"),
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.Terminal,
            contentDescription = null,
            tint = OpticalTeal,
            modifier = Modifier.size(24.dp),
          )
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Launch Built-in RFB Workstation",
              style = MaterialTheme.typography.titleSmall,
              color = TextPrimary,
            )
            Text(
              text = "Opens live RFC 6143 VNC desktop inside an HTML5 browser window",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
          Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "Launch",
            tint = OpticalTeal,
          )
        }
      }

      ScrollableTabRow(
        selectedTabIndex = selectedTab,
        containerColor = ElevatedGlassSurface,
        contentColor = OpticalCyan,
        edgePadding = 4.dp,
        indicator = { tabPositions ->
          TabRowDefaults.SecondaryIndicator(
            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
            color = OpticalCyan,
          )
        },
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
      ) {
        Tab(
          selected = selectedTab == 0,
          onClick = { selectedTab = 0 },
          text = { Text("TigerVNC", style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("tab_direct_vnc"),
        )
        Tab(
          selected = selectedTab == 1,
          onClick = { selectedTab = 1 },
          text = { Text("Apollo / Artemis", style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("tab_apollo_artemis"),
        )
        Tab(
          selected = selectedTab == 2,
          onClick = { selectedTab = 2 },
          text = { Text("WebRTC", style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("tab_webrtc"),
        )
        Tab(
          selected = selectedTab == 3,
          onClick = { selectedTab = 3 },
          text = { Text("Web / noVNC", style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("tab_web_vnc"),
        )
        Tab(
          selected = selectedTab == 4,
          onClick = { selectedTab = 4 },
          text = { Text("HUD Widgets", style = MaterialTheme.typography.labelMedium) },
          modifier = Modifier.testTag("tab_widgets"),
        )
      }

      val fieldColors =
        OutlinedTextFieldDefaults.colors(
          focusedBorderColor = OpticalCyan,
          unfocusedBorderColor = HairlineBorder,
          focusedLabelColor = OpticalCyan,
          unfocusedLabelColor = TextSecondary,
          focusedTextColor = TextPrimary,
          unfocusedTextColor = TextPrimary,
        )

      when (selectedTab) {
        0 -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = "TigerVNC & RFB compatible: supports VeNCrypt TLS (TLSNone, TLSVnc, TLSPlain, X509), Hextile, RRE, and ExtendedDesktopSize.",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = vncHost,
                onValueChange = { vncHost = it },
                label = { Text("Host / IP (:display ok)") },
                placeholder = { Text("192.168.1.50:1") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.weight(2.2f).testTag("input_vnc_host"),
              )
              OutlinedTextField(
                value = vncPort,
                onValueChange = { vncPort = it.filter { ch -> ch.isDigit() } },
                label = { Text("Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = fieldColors,
                modifier = Modifier.weight(1f).testTag("input_vnc_port"),
              )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = vncUsername,
                onValueChange = { vncUsername = it },
                label = { Text("User (TLSPlain opt.)") },
                placeholder = { Text("ubuntu") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.weight(1f).testTag("input_vnc_username"),
              )
              OutlinedTextField(
                value = vncPassword,
                onValueChange = { vncPassword = it },
                label = { Text("VNC Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = fieldColors,
                modifier = Modifier.weight(1f),
              )
            }
            OutlinedTextField(
              value = vncLabel,
              onValueChange = { vncLabel = it },
              label = { Text("Window Label (optional)") },
              placeholder = { Text("Linux TigerVNC :1") },
              singleLine = true,
              colors = fieldColors,
              modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              Checkbox(
                checked = saveVncBookmark,
                onCheckedChange = { saveVncBookmark = it },
                colors = CheckboxDefaults.colors(checkedColor = OpticalCyan),
              )
              Text("Save TigerVNC host to bookmarks", style = MaterialTheme.typography.bodySmall)
            }
            Button(
              onClick = {
                val parsedPort = vncPort.toIntOrNull() ?: 5900
                if (vncHost.isNotBlank()) {
                  onLaunchDirectVnc(
                    vncLabel,
                    vncHost,
                    parsedPort,
                    vncPassword,
                    saveVncBookmark,
                    vncUsername,
                  )
                  onDismiss()
                }
              },
              enabled = vncHost.isNotBlank(),
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_connect_direct_vnc"),
              colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.Default.Computer, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open TigerVNC Browser Window", fontWeight = FontWeight.SemiBold)
            }
          }
        }
        1 -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = ElevatedGlassSurface.copy(alpha = 0.72f),
              border =
                BorderStroke(
                  1.dp,
                  if (installedArtemis != null) HudPhosphorGreen.copy(alpha = 0.55f)
                  else HudAmber.copy(alpha = 0.45f),
                ),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Default.Gamepad,
                  contentDescription = null,
                  tint = if (installedArtemis != null) HudPhosphorGreen else HudAmber,
                  modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text =
                      if (installedArtemis != null) "Client Detected: ${installedArtemis.appLabel}"
                      else "Artemis Client Not Installed",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                  )
                  Text(
                    text =
                      installedArtemis?.packageName
                        ?: "Tap Launch Artemis to open ClassicOldSong/moonlight-android releases",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                  )
                }
                OutlinedButton(
                  onClick = {
                    onLaunchArtemisApp()
                    onDismiss()
                  },
                  border = BorderStroke(1.dp, OpticalTeal.copy(alpha = 0.65f)),
                  shape = RoundedCornerShape(8.dp),
                  modifier = Modifier.height(48.dp).testTag("btn_launch_artemis"),
                ) {
                  Icon(
                    imageVector = Icons.Default.OpenInNew,
                    contentDescription = null,
                    tint = OpticalTeal,
                    modifier = Modifier.size(15.dp),
                  )
                  Spacer(Modifier.width(4.dp))
                  Text(
                    text = if (installedArtemis != null) "Launch" else "Get APK",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalTeal,
                  )
                }
              }
            }

            Text(
              text = "Connect to Apollo (Sunshine fork) to pair directly with PrismAR, pull up live H.264 streams in-app with mouse & keyboard, or open Web UI (:47990).",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = apolloHost,
                onValueChange = { apolloHost = it },
                label = { Text("Apollo Host / Tailscale IP") },
                placeholder = { Text("192.168.1.100") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.weight(2f).testTag("input_apollo_host"),
              )
              OutlinedTextField(
                value = apolloWebPort,
                onValueChange = { apolloWebPort = it.filter { ch -> ch.isDigit() } },
                label = { Text("Web") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = fieldColors,
                modifier = Modifier.weight(0.9f),
              )
              OutlinedTextField(
                value = apolloHttpPort,
                onValueChange = { apolloHttpPort = it.filter { ch -> ch.isDigit() } },
                label = { Text("API") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = fieldColors,
                modifier = Modifier.weight(0.9f),
              )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = apolloAdminUser,
                onValueChange = { apolloAdminUser = it },
                label = { Text("Admin User (PIN/Apps)") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.weight(1f),
              )
              OutlinedTextField(
                value = apolloAdminPass,
                onValueChange = { apolloAdminPass = it },
                label = { Text("Admin Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = fieldColors,
                modifier = Modifier.weight(1f),
              )
            }
            OutlinedTextField(
              value = apolloLabel,
              onValueChange = { apolloLabel = it },
              label = { Text("Host Label (optional)") },
              placeholder = { Text("Gaming Rig (Apollo)") },
              singleLine = true,
              colors = fieldColors,
              modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              Checkbox(
                checked = saveApolloBookmark,
                onCheckedChange = { saveApolloBookmark = it },
                colors = CheckboxDefaults.colors(checkedColor = OpticalTeal),
              )
              Text("Save Apollo host to bookmarks", style = MaterialTheme.typography.bodySmall)
            }
            Button(
              onClick = {
                val webP = apolloWebPort.toIntOrNull() ?: 47990
                val httpP = apolloHttpPort.toIntOrNull() ?: 47989
                if (apolloHost.isNotBlank()) {
                  onLaunchApolloArtemis(
                    apolloLabel,
                    apolloHost,
                    httpP,
                    webP,
                    apolloAdminUser,
                    apolloAdminPass,
                    saveApolloBookmark,
                  )
                  onDismiss()
                }
              },
              enabled = apolloHost.isNotBlank(),
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_open_apollo_panel"),
              colors = ButtonDefaults.buttonColors(containerColor = OpticalTeal, contentColor = ObsidianVoid),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.Default.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open Apollo Stream Control", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
              onClick = {
                val webP = apolloWebPort.toIntOrNull() ?: 47990
                if (apolloHost.isNotBlank()) {
                  onLaunchApolloWebUi(
                    apolloLabel,
                    apolloHost,
                    webP,
                    apolloAdminUser,
                    apolloAdminPass,
                    saveApolloBookmark,
                  )
                  onDismiss()
                }
              },
              enabled = apolloHost.isNotBlank(),
              border = BorderStroke(1.dp, OpticalCyan.copy(alpha = 0.65f)),
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_open_apollo_webui"),
            ) {
              Icon(Icons.Default.Language, contentDescription = null, tint = OpticalCyan, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open Apollo Web UI (:${apolloWebPort.ifBlank { "47990" }})", color = OpticalCyan)
            }
          }
        }
        2 -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = "Native hardware-decoded WebRTC stream with STUN/TURN ICE traversal, codec prioritization, and DataChannel mouse + keyboard.",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )

            // Signaling Mode Pills
            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              WebRtcSignalingMode.entries.forEach { mode ->
                val active = rtcSignalingMode == mode
                Surface(
                  shape = RoundedCornerShape(8.dp),
                  color = if (active) OpticalCyan else ElevatedGlassSurface,
                  border = BorderStroke(1.dp, if (active) OpticalCyan else HairlineBorder),
                  modifier =
                    Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .clickable {
                        rtcSignalingMode = mode
                        if (mode == WebRtcSignalingMode.WHEP_HTTP && (rtcUrl == "wss://" || rtcUrl.isBlank())) {
                          rtcUrl = "http://"
                        } else if (mode == WebRtcSignalingMode.WEBSOCKET && rtcUrl == "http://") {
                          rtcUrl = "wss://"
                        }
                      }
                      .testTag("rtc_mode_${mode.name.lowercase()}"),
                ) {
                  Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) ObsidianVoid else TextPrimary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  )
                }
              }
            }

            if (rtcSignalingMode != WebRtcSignalingMode.MANUAL_SDP) {
              OutlinedTextField(
                value = rtcUrl,
                onValueChange = { rtcUrl = it },
                label = {
                  Text(
                    if (rtcSignalingMode == WebRtcSignalingMode.WHEP_HTTP) "WHEP Endpoint URL (http/https)"
                    else "Signaling WebSocket URL (ws/wss)"
                  )
                },
                placeholder = {
                  Text(
                    if (rtcSignalingMode == WebRtcSignalingMode.WHEP_HTTP) "http://100.81.87.5:8889/desktop/whep"
                    else "wss://100.81.87.5:8080/ws"
                  )
                },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth().testTag("input_rtc_url"),
              )
              OutlinedTextField(
                value = rtcAuthToken,
                onValueChange = { rtcAuthToken = it },
                label = { Text("Bearer Token or user:pass (optional)") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
              )
            } else {
              Text(
                text = "Manual SDP opens immediately, gathers all Tailscale/LAN/STUN ICE candidates, and lets you copy the Offer & paste Answer SDP inside the window.",
                style = MaterialTheme.typography.labelSmall,
                color = OpticalCyan,
              )
            }

            OutlinedTextField(
              value = rtcLabel,
              onValueChange = { rtcLabel = it },
              label = { Text("Stream Label (optional)") },
              placeholder = { Text("Desktop WebRTC") },
              singleLine = true,
              colors = fieldColors,
              modifier = Modifier.fillMaxWidth(),
            )

            // Pre-configured STUN / TURN ICE & Codec Panel
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = ElevatedGlassSurface.copy(alpha = 0.72f),
              border = BorderStroke(1.dp, HairlineBorder),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = "ICE / TURN & CODEC (NAT & TAILSCALE)",
                  style = MaterialTheme.typography.labelSmall,
                  color = OpticalCyan,
                  fontWeight = FontWeight.Bold,
                )
                OutlinedTextField(
                  value = rtcStunUrl,
                  onValueChange = { rtcStunUrl = it },
                  label = { Text("STUN Server URI") },
                  singleLine = true,
                  colors = fieldColors,
                  modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                  value = rtcTurnUrl,
                  onValueChange = { rtcTurnUrl = it },
                  label = { Text("TURN Server URI (opt. for strict NAT)") },
                  placeholder = { Text("turn:host:3478?transport=udp") },
                  singleLine = true,
                  colors = fieldColors,
                  modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  OutlinedTextField(
                    value = rtcTurnUser,
                    onValueChange = { rtcTurnUser = it },
                    label = { Text("TURN User") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f),
                  )
                  OutlinedTextField(
                    value = rtcTurnPass,
                    onValueChange = { rtcTurnPass = it },
                    label = { Text("TURN Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = fieldColors,
                    modifier = Modifier.weight(1f),
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text("Codec:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                  listOf("H264", "AUTO", "VP8", "VP9", "AV1").forEach { codec ->
                    val selected = rtcCodec == codec
                    Surface(
                      shape = RoundedCornerShape(6.dp),
                      color = if (selected) OpticalTeal else ObsidianVoid,
                      border = BorderStroke(1.dp, if (selected) OpticalTeal else HairlineBorder),
                      modifier =
                        Modifier
                          .clip(RoundedCornerShape(6.dp))
                          .clickable { rtcCodec = codec },
                    ) {
                      Text(
                        text = codec,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) ObsidianVoid else TextPrimary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                      )
                    }
                  }
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                      checked = rtcCreateOffer,
                      onCheckedChange = { rtcCreateOffer = it },
                      colors = CheckboxDefaults.colors(checkedColor = OpticalCyan),
                    )
                    Text("Create Offer", style = MaterialTheme.typography.labelSmall)
                  }
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                      checked = rtcForceRelay,
                      onCheckedChange = { rtcForceRelay = it },
                      colors = CheckboxDefaults.colors(checkedColor = HudAmber),
                    )
                    Text("Force TURN", style = MaterialTheme.typography.labelSmall)
                  }
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                      checked = rtcTrustLanTls,
                      onCheckedChange = { rtcTrustLanTls = it },
                      colors = CheckboxDefaults.colors(checkedColor = OpticalTeal),
                    )
                    Text("LAN TLS", style = MaterialTheme.typography.labelSmall)
                  }
                }
              }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              Checkbox(
                checked = saveRtcBookmark,
                onCheckedChange = { saveRtcBookmark = it },
                colors = CheckboxDefaults.colors(checkedColor = OpticalCyan),
              )
              Text("Save WebRTC profile to bookmarks", style = MaterialTheme.typography.bodySmall)
            }

            val canLaunchRtc =
              rtcSignalingMode == WebRtcSignalingMode.MANUAL_SDP ||
                rtcUrl.trim().length > 6
            Button(
              onClick = {
                onLaunchWebRtcStream(
                  rtcLabel,
                  rtcUrl,
                  rtcSignalingMode,
                  rtcStunUrl,
                  rtcTurnUrl,
                  rtcTurnUser,
                  rtcTurnPass,
                  rtcAuthToken,
                  rtcCodec,
                  rtcForceRelay,
                  rtcCreateOffer,
                  rtcTrustLanTls,
                  saveRtcBookmark,
                )
                onDismiss()
              },
              enabled = canLaunchRtc,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_open_webrtc_stream"),
              colors = ButtonDefaults.buttonColors(containerColor = OpticalCyan, contentColor = ObsidianVoid),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open Spatial WebRTC Stream", fontWeight = FontWeight.SemiBold)
            }
          }
        }
        3 -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = "Open a MoonlightWeb, VDO.Ninja, noVNC, KasmVNC, or any WebRTC/HTTPS URL inside a floating spatial browser.",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            OutlinedTextField(
              value = webUrl,
              onValueChange = { webUrl = it },
              label = { Text("Browser / noVNC URL") },
              placeholder = { Text("http://192.168.1.50:6080/vnc.html") },
              singleLine = true,
              colors = fieldColors,
              modifier = Modifier.fillMaxWidth().testTag("input_web_url"),
            )
            OutlinedTextField(
              value = webLabel,
              onValueChange = { webLabel = it },
              label = { Text("Window Label (optional)") },
              placeholder = { Text("Proxmox Console") },
              singleLine = true,
              colors = fieldColors,
              modifier = Modifier.fillMaxWidth(),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                  checked = treatAsWebVnc,
                  onCheckedChange = { treatAsWebVnc = it },
                  colors = CheckboxDefaults.colors(checkedColor = OpticalTeal),
                )
                Text("Tag as VNC", style = MaterialTheme.typography.bodySmall)
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                  checked = saveWebBookmark,
                  onCheckedChange = { saveWebBookmark = it },
                  colors = CheckboxDefaults.colors(checkedColor = OpticalCyan),
                )
                Text("Save bookmark", style = MaterialTheme.typography.bodySmall)
              }
            }
            Button(
              onClick = {
                if (webUrl.trim().length > 7) {
                  onLaunchWebUrl(webLabel, webUrl, treatAsWebVnc, saveWebBookmark)
                  onDismiss()
                }
              },
              enabled = webUrl.trim().length > 7,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_open_web_url"),
              colors = ButtonDefaults.buttonColors(containerColor = OpticalTeal, contentColor = ObsidianVoid),
              shape = RoundedCornerShape(12.dp),
            ) {
              Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open Spatial Browser Window", fontWeight = FontWeight.SemiBold)
            }
          }
        }
        4 -> {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                onClick = {
                  onLaunchWidget(WindowKind.ORACLE_BRIEFING)
                  onDismiss()
                },
                modifier = Modifier.weight(1f).height(54.dp).testTag("btn_add_oracle_briefing"),
                border = BorderStroke(1.dp, OpticalCyan.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(12.dp),
              ) {
                Icon(Icons.Default.Dashboard, contentDescription = null, tint = OpticalCyan)
                Spacer(Modifier.width(8.dp))
                Text("Oracle Hub", color = TextPrimary)
              }
              OutlinedButton(
                onClick = {
                  onLaunchWidget(WindowKind.ORACLE_SCAN)
                  onDismiss()
                },
                modifier = Modifier.weight(1f).height(54.dp).testTag("btn_add_oracle_scan"),
                border = BorderStroke(1.dp, HudAmber.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(12.dp),
              ) {
                Icon(Icons.Default.Psychology, contentDescription = null, tint = HudAmber)
                Spacer(Modifier.width(8.dp))
                Text("Detective Scan", color = TextPrimary)
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                onClick = {
                  onLaunchWidget(WindowKind.HUD_TELEMETRY)
                  onDismiss()
                },
                modifier = Modifier.weight(1f).height(54.dp).testTag("btn_add_hud_telemetry"),
                border = BorderStroke(1.dp, HudAmber.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(12.dp),
              ) {
                Icon(Icons.Default.Speed, contentDescription = null, tint = HudAmber)
                Spacer(Modifier.width(8.dp))
                Text("HUD Telemetry", color = TextPrimary)
              }
              OutlinedButton(
                onClick = {
                  onLaunchWidget(WindowKind.SPATIAL_NOTES)
                  onDismiss()
                },
                modifier = Modifier.weight(1f).height(54.dp).testTag("btn_add_spatial_notes"),
                border = BorderStroke(1.dp, HudPhosphorGreen.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(12.dp),
              ) {
                Icon(Icons.Default.EditNote, contentDescription = null, tint = HudPhosphorGreen)
                Spacer(Modifier.width(8.dp))
                Text("Spatial Notes", color = TextPrimary)
              }
            }
          }
        }
      }

      if (savedProfiles.isNotEmpty()) {
        HorizontalDivider(color = HairlineBorder)
        Text(
          text = "SAVED HOST & STREAM BOOKMARKS",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          savedProfiles.forEach { profile ->
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = ElevatedGlassSurface,
              border = BorderStroke(1.dp, HairlineBorder),
              modifier =
                Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .clickable {
                    onOpenProfile(profile)
                    onDismiss()
                  },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector =
                    when (profile.mode) {
                      VncConnectionMode.APOLLO_ARTEMIS -> Icons.Default.Gamepad
                      VncConnectionMode.WEBRTC_STREAM -> Icons.Default.Router
                      else -> Icons.Default.Bookmark
                    },
                  contentDescription = null,
                  tint =
                    if (profile.mode == VncConnectionMode.APOLLO_ARTEMIS) OpticalTeal
                    else OpticalCyan,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(profile.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                  Text(
                    text =
                      when (profile.mode) {
                        VncConnectionMode.DIRECT_RFB -> {
                          val userPrefix = if (profile.username.isNotBlank()) "${profile.username}@" else ""
                          "TigerVNC/RFB $userPrefix${profile.host}:${profile.port}"
                        }
                        VncConnectionMode.APOLLO_ARTEMIS ->
                          "Apollo ${profile.host} (Web :${profile.apolloWebPort})"
                        VncConnectionMode.WEBRTC_STREAM ->
                          "WebRTC ${profile.webrtcSignalingMode.label} (${profile.webrtcCodec}) • ${profile.webUrl.ifBlank { "Manual SDP" }}"
                        else -> profile.webUrl
                      },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                  )
                }
                IconButton(onClick = { onDeleteProfile(profile.id) }) {
                  Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete bookmark",
                    tint = SignalCoral,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
