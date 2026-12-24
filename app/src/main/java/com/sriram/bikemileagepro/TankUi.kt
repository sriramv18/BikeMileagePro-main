package com.sriram.bikemileagepro

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
private fun FuelGlass(fraction: Float, low: Boolean) {
    val fill by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "Tank level")
    val dark = darkAppearance
    val liquid = when {
        low -> Color(0xFFE74B43)
        fraction < 0.25f -> Color(0xFFEB9C21)
        else -> Color(0xFF009A61)
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1.65f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val glass = Path().apply {
                moveTo(.06f*w, .84f*h)
                cubicTo(.22f*w,.42f*h,.38f*w,.15f*h,.68f*w,.15f*h)
                cubicTo(1.08f*w,.15f*h,1.03f*w,.78f*h,.75f*w,.88f*h)
                cubicTo(.53f*w,.95f*h,.38f*w,.81f*h,.12f*w,.94f*h)
                quadraticBezierTo(.02f*w,.97f*h,.06f*w,.84f*h)
                close()
            }
            drawOval(liquid.copy(alpha = .18f), Offset(.12f*w,.89f*h), Size(.76f*w,.08f*h))
            val silver = Brush.horizontalGradient(listOf(Color(0xFF65828B),Color.White,Color(0xFF72949B),
                Color.White,Color(0xFF425967)), .56f*w,.78f*w)
            drawRoundRect(silver, Offset(.56f*w,.045f*h), Size(.22f*w,.13f*h), CornerRadius(.035f*h))
            drawOval(silver, Offset(.56f*w,.02f*h), Size(.22f*w,.07f*h))
            clipPath(glass) {
                drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha=.48f),Color(0x226BBFD2),Color(0x66569095))))
                val y = h * (.94f - fill * .83f)
                if (fill > 0f) {
                    val surface = Path().apply {
                        moveTo(0f,y)
                        cubicTo(.34f*w,y+.08f*h,.64f*w,y-.07f*h,w,y)
                        lineTo(w,h)
                        lineTo(0f,h)
                        close()
                    }
                    drawPath(surface, Brush.verticalGradient(listOf(liquid, androidx.compose.ui.graphics.lerp(liquid, Color.Black, .32f), androidx.compose.ui.graphics.lerp(liquid, Color.White, .24f), liquid), y,h))
                    repeat(11) { i ->
                        val x = (.24f + (i * 37 % 61) / 100f) * w
                        val cy = y + (.12f + (i * 23 % 68) / 100f) * (h - y)
                        if (cy > y + h * .05f) drawCircle(Color.White.copy(alpha = .42f),
                            (1 + i % 3) * w / 280f, Offset(x, cy), style = Stroke(.5.dp.toPx()))
                    }
                    drawPath(surface, Color.White.copy(alpha=.8f), style = Stroke(1.6.dp.toPx()))
                }
                drawPath(glass, Brush.horizontalGradient(listOf(Color.White,Color.Transparent,Color.White)),
                    style = Stroke(10.dp.toPx()))
                drawLine(Color.White.copy(alpha=.68f),Offset(.32f*w,.43f*h),Offset(.46f*w,.29f*h),
                    3.dp.toPx(),StrokeCap.Round)
            }
            val rim = Brush.linearGradient(listOf(Color(0xFF547075), Color.White, Color(0xFF496469), Color.White, Color(0xFF233C42)))
            drawPath(glass, rim, style = Stroke(3.dp.toPx()))
            drawPath(glass, if (dark) Color(0xFF88DAEA) else Color(0xFF547F83), style = Stroke(1.dp.toPx()))
        }
        Text("${(fill * 100).roundToInt()}%", Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 16.dp)
            .background(Color(0xB0103037), RoundedCornerShape(12.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
private fun Reservoir(fraction: Float) {
    val level = fraction.coerceIn(0f, 1f)
    val fill by animateFloatAsState(level, label = "Reservoir level")
    val dark = darkAppearance
    val liquid = when {
        level <= .10f -> Color(0xFFFF4036)
        level <= .30f -> Color(0xFFFFB11B)
        else -> Color(0xFF04C977)
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1.65f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            scale(size.width / 330f, size.height / 200f, pivot = Offset.Zero) {
                val metal = listOf(Color(0xFF293942), Color.White, Color(0xFF697A83),
                    Color(0xFF202F36), Color(0xFFE4F4F6), Color(0xFF50646A))
                val chrome = Brush.linearGradient(metal, Offset(25f, 45f), Offset(280f, 188f))
                val body = Path().apply {
                    moveTo(12f, 84f)
                    cubicTo(12f, 62f, 60f, 55f, 117f, 35f)
                    lineTo(266f, 35f)
                    cubicTo(277f, 35f, 318f, 67f, 318f, 83f)
                    lineTo(318f, 160f)
                    cubicTo(318f, 181f, 308f, 190f, 289f, 190f)
                    lineTo(40f, 190f)
                    cubicTo(20f, 190f, 12f, 180f, 12f, 160f)
                    close()
                }
                drawOval(Color.Black.copy(alpha = .17f), Offset(15f, 182f), Size(300f, 17f))
                rotate(-18f, Offset(74f, 39f)) {
                    drawRect(Brush.horizontalGradient(metal, 51f, 97f), Offset(51f, 29f), Size(46f, 23f))
                    drawRoundRect(Brush.horizontalGradient(metal, 40f, 108f), Offset(40f, 14f), Size(68f, 21f), CornerRadius(5f))
                    repeat(21) { i -> drawLine(Color.Black.copy(alpha = .38f), Offset(44f+i*3,18f), Offset(44f+i*3,32f), 1f) }
                    drawOval(chrome, Offset(40f, 9f), Size(68f, 10f))
                }
                clipPath(body) {
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha=.4f),
                        if (dark) Color(0xFF192630) else Color(0xFFCEE6E3), Color(0x88567D86))))
                    val y = 190f - fill * 155f
                    if (fill > 0f) {
                        val wave = if (fill < .05f || fill > .95f) 0f else 9f
                        val surface = Path().apply {
                            moveTo(0f,y)
                            cubicTo(60f,y+wave,110f,y-wave,164f,y)
                            cubicTo(210f,y+wave,265f,y-wave,330f,y)
                            lineTo(330f,205f); lineTo(0f,205f); close()
                        }
                        drawPath(surface, Brush.verticalGradient(listOf(liquid,lerp(liquid,Color.Black,.44f),liquid),y,200f))
                        drawPath(surface, Color.White.copy(alpha=.82f), style=Stroke(2f))
                        repeat(12) { i ->
                            drawCircle(Color.White.copy(alpha=.42f), 1f+i%3,
                                Offset(35f+(i*47)%215, y+8f+(190f-y)*((i*19)%80)/100f), style=Stroke(1f))
                        }
                    }
                    val pipe = Path().apply {
                        moveTo(267f,44f); cubicTo(244f,51f,246f,71f,246f,95f); lineTo(246f,184f)
                    }
                    drawPath(pipe, Brush.horizontalGradient(metal,241f,253f), style=Stroke(9f))
                    drawRect(chrome, Offset(238f,164f),Size(16f,21f))
                    val braces = Path().apply {
                        moveTo(54f,70f); lineTo(235f,173f)
                        moveTo(53f,174f); lineTo(236f,67f)
                    }
                    drawPath(braces, Color.Black.copy(alpha=.28f), style=Stroke(9f,cap=StrokeCap.Round))
                    drawPath(braces, Color.White.copy(alpha=.45f), style=Stroke(3f,cap=StrokeCap.Round))
                    repeat(6) { i ->
                        val h = 77f+i*19f
                        drawLine(if (dark || h > y) Color.White else Color.DarkGray, Offset(274f,h),Offset(288f,h),2f)
                    }
                    drawPath(body,Color.White.copy(alpha=.34f),style=Stroke(22f))
                }
                drawPath(body,chrome,style=Stroke(7f))
                drawPath(body,Color.White.copy(alpha=.65f),style=Stroke(1.4f))
            }
        }
        Text("${(fill*100).roundToInt()}%", Modifier.offset(y = 7.dp)
            .background(Color(0xED102029), RoundedCornerShape(9.dp)).padding(horizontal=9.dp,vertical=3.dp),
            color=Color.White, fontWeight=FontWeight.Bold, fontSize=16.sp)
    }
}

@Composable
internal fun TankCard(tank: TankState, motorcycle: Boolean, onFuel: () -> Unit, open: (String) -> Unit) {
    val p = tank.profile ?: return
    val gradient = if (darkAppearance) listOf(Color(0xFF09444A), Color(0xFF082332))
        else listOf(Color(0xFFC6F8E6), Color(0xFFEBFFF7))
    Surface(shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, CardBorder)) {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(gradient)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CardLabel("Estimated range")
                    Text("${fmt(tank.range, 0)} km", color = TripAccent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("${fmt(tank.remaining, 2)} L of ${fmt(p.capacity, 1)} L", color = White, fontSize = 14.sp)
                }
                Box(Modifier.weight(1.18f).clickable { open("history") }) {
                    val fraction = (tank.remaining / p.capacity).toFloat()
                    if (motorcycle) FuelGlass(fraction, tank.low) else Reservoir(fraction)
                }
            }
            if (tank.uncertain) Text("Check fuel level. Route gaps or a balance limit affected this estimate.", color = Orange, fontSize = 12.sp)
            if (tank.low) Text("Low fuel · Check the vehicle gauge", color = Red, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onFuel, modifier = Modifier.weight(1f)) { Text("+ Add fuel") }
                OutlinedButton(onClick = { open("adjust") }, modifier = Modifier.weight(1f)) { Text("Adjust level", color = TripAccent) }
            }
        }
    }
}

private fun String.tankNumber() = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

@Composable
internal fun TankEditor(env: Env, id: Long, tank: TankState, details: VehicleDetails, adjust: Boolean,
    riding: Boolean, dismiss: () -> Unit) {
    val p = tank.profile
    val levelRequired = adjust || p == null
    var capacity by rememberSaveable { mutableStateOf((p?.capacity ?: details.tankLitres)?.toString().orEmpty()) }
    var level by rememberSaveable { mutableStateOf(if (adjust) tank.remaining.toString() else "") }
    var mileage by rememberSaveable { mutableStateOf(p?.expected?.toString() ?: tank.rate.takeIf { it > 0 }?.toString().orEmpty()) }
    var price by rememberSaveable { mutableStateOf(p?.price?.toString().orEmpty()) }
    var warning by rememberSaveable { mutableStateOf(p?.warning?.toString() ?: "2") }
    var auto by rememberSaveable { mutableStateOf(p?.automatic ?: true) }
    var error by remember { mutableStateOf("") }
    FormSheet(if (adjust) "Adjust fuel level" else "Virtual fuel tank", dismiss) {
                if (!adjust) DarkField("Capacity (L)", capacity, { capacity = it }, KeyboardType.Decimal)
                if (levelRequired) {
                    DarkField("Fuel in tank now (L)", level, { level = it }, KeyboardType.Decimal)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("0", "¼", "½", "¾", "Full").forEachIndexed { index, label ->
                            Text(label, Modifier.clickable {
                                capacity.tankNumber()?.let { level = (it * index / 4).toString() }
                            }.padding(8.dp), color = TripAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                    CardLabel("Sets the balance now. Earlier rides and receipts stay in history.")
                }
                if (!adjust) {
                    DarkField("Expected mileage (km/L)", mileage, { mileage = it }, KeyboardType.Decimal)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Learn from recorded mileage", Modifier.weight(1f), color = White, fontSize = 13.sp)
                        Switch(checked = auto, onCheckedChange = { auto = it })
                    }
                    DarkField("Fuel price (₹/L)", price, { price = it }, KeyboardType.Decimal)
                    DarkField("Low fuel alert (L)", warning, { warning = it }, KeyboardType.Decimal)
                    CardLabel("Changing mileage recalculates estimated usage. Recorded fuel takes priority.")
                }
                if (riding) Text("Finish the active ride before changing the tank.", color = Orange)
                if (error.isNotBlank()) Text(error, color = Red)
        Button(modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !riding, onClick = {
            val cap = capacity.tankNumber() ?: 0.0
            val fuel = level.tankNumber()
            val config = TankProfile(cap, mileage.tankNumber() ?: 0.0, price.tankNumber() ?: 0.0,
                warning.tankNumber() ?: -1.0, auto)
            when {
                cap <= 0 -> error = "Enter the tank capacity in litres."
                config.expected <= 0 -> error = "Enter expected mileage in km/L."
                config.price <= 0 -> error = "Enter the fuel price in ₹ per litre."
                config.warning !in 0.0..cap -> error = "Alert must be within tank capacity."
                levelRequired && (fuel == null || fuel !in 0.0..cap) -> error = "Enter the current fuel within capacity."
                else -> {
                    env.db.saveTank(id, config, if (levelRequired) fuel else null)
                    saveVehicleDetails(env.context, id, VehicleDetails(cap, details.nextServiceKm))
                    env.bump()
                    dismiss()
                }
            }
        }) { Text("Save fuel settings") }
    }
}

@Composable
internal fun TankHistory(tank: TankState, dismiss: () -> Unit, refill: () -> Unit, adjust: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, containerColor = Panel,
        title = { Text("Virtual tank history", color = White) },
        text = {
            Column {
                CardLabel("Balances since setup · estimates in litres")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(tank.lines) { line ->
                        val event = line.event
                        val label = when {
                            event.kind == 0 -> "Level set"
                            event.full -> "Full refill"
                            event.kind == 1 -> "Refill"
                            line.estimated -> "Ride · est."
                            else -> "Ride · recorded"
                        }
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text("$label  ${fmt(event.litres, 3)} L", color = White, fontWeight = FontWeight.Bold)
                            CardLabel("${event.date} · ${fmt(line.balance, 2)} L left")
                            event.trip?.let { CardLabel("${fmt(it.distanceKm, 2)} km · ${it.quality}") }
                        }
                        HorizontalDivider(color = CardBorder)
                    }
                }
                TextButton(onClick = refill) { Text("Add missed refill", color = TripAccent) }
                TextButton(onClick = adjust) { Text("Correct fuel level", color = TripAccent) }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Close", color = TripAccent) } })
}
