
package com.exprawdev.zerocy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LocationSharingCard(
    pairingConnected: Boolean
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Location Sharing",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        "Automatic device location updates",
                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (pairingConnected) {
                        Color(0xFFE5F6EC)
                    } else {
                        Color(0xFFF0F1F3)
                    }
                ) {
                    Text(
                        if (pairingConnected) "CONNECTED" else "OFFLINE",
                        modifier = Modifier.padding(
                            horizontal = 11.dp,
                            vertical = 7.dp
                        ),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (pairingConnected) {
                            Color(0xFF16834A)
                        } else {
                            Color.Gray
                        }
                    )
                }
            }

            Text(
                if (pairingConnected) {
                    "Location sharing is managed automatically while this device is paired."
                } else {
                    "Connect this device to Zeropy Parent to enable location sharing."
                },
                fontSize = 13.sp,
                color = Color.DarkGray
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFF3F7FC)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "When Zerocy is open",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF123456)
                    )

                    Text(
                        "Location update target: every 5 seconds.",
                        fontSize = 12.sp,
                        color = Color.DarkGray
                    )

                    Text(
                        "When Zerocy is in the background",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF123456)
                    )

                    Text(
                        "WorkManager runs periodically, with a minimum interval of 15 minutes. Android may delay background updates.",
                        fontSize = 12.sp,
                        color = Color.DarkGray
                    )
                }
            }

            if (pairingConnected) {
                Text(
                    "No manual start or stop is required.",
                    fontSize = 12.sp,
                    color = Color(0xFF16834A),
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
