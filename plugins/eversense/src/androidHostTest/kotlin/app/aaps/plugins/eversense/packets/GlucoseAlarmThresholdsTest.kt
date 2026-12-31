package app.aaps.plugins.eversense.packets

import app.aaps.plugins.eversense.EversenseGattCallback
import app.aaps.plugins.eversense.packets.e3.SetSettingGlucoseHighEnablePacket
import app.aaps.plugins.eversense.packets.e365.Eversense365Packets
import app.aaps.plugins.eversense.packets.e365.GetPatientSettingsPacket
import app.aaps.plugins.eversense.packets.e365.SetHighGlucoseAlarmEnabled365Packet
import app.aaps.plugins.eversense.packets.e365.SetLowGlucoseAlarm365Packet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class GlucoseAlarmThresholdsTest {

    @Test fun reads365ThresholdsAndTargetsFromPatientInformation() {
        val patientInfo = UByteArray(65).apply {
            this[44] = 1u
            this[47] = 70u
            this[49] = 180u
            this[59] = 1u
            this[60] = 250u
            this[62] = 180u
            this[63] = 65u
        }
        val callback = mock<EversenseGattCallback>()
        whenever(callback.is365()).thenReturn(true)
        whenever(callback.writePacket<GetPatientSettingsPacket.Response>(any(), any())).thenAnswer { call ->
            val packet = call.getArgument<GetPatientSettingsPacket>(0)
            packet.appendData(patientInfo)
            requireNotNull(packet.parseResponse())
        }

        val values = callback.readGlucoseAlarmThresholds()

        assertEquals(65, values.low)
        assertEquals(250, values.high)
        assertTrue(values.highEnabled)
        assertEquals(AlarmOptions365(doNotDisturb = true, highSnoozeMinutes = 180), values.options365)
        assertTrue(values.acceptsOptions(AlarmOptions365(doNotDisturb = false, highSnoozeMinutes = 15)))
        assertFalse(values.acceptsOptions(AlarmOptions365(doNotDisturb = true, highSnoozeMinutes = 16)))
        assertEquals(55..69, values.lowRange)
        assertEquals(181..350, values.highRange)
        assertTrue(values.accepts(60, 260))
        assertFalse(values.accepts(70, 260))
        assertFalse(values.accepts(60, 180))
    }

    @Test fun writesOnlyChanged365Settings() {
        val callback = mock<EversenseGattCallback>()
        whenever(callback.is365()).thenReturn(true)
        val sent = mutableListOf<EversenseBasePacket>()
        whenever(callback.writePacket<EversenseBasePacket.Response>(any(), any())).thenAnswer { call ->
            val packet = call.getArgument<EversenseBasePacket>(0)
            sent += packet
            packet.parseResponse()
        }
        val loaded = GlucoseAlarmThresholds(1L, 65, 250, 55..69, 181..350, true)

        callback.writeChangedGlucoseAlarmThresholds(loaded, 60, 250, false)

        assertEquals(listOf(SetLowGlucoseAlarm365Packet::class, SetHighGlucoseAlarmEnabled365Packet::class), sent.map { it::class })
        assertEquals(listOf(60.toByte(), 0.toByte()), sent[0].getRequestData().toList())
        assertEquals(listOf(0.toByte()), sent[1].getRequestData().toList())
    }

    @Test fun writes365AlarmOptionsAsSingleByteSettings() {
        val callback = mock<EversenseGattCallback>()
        whenever(callback.is365()).thenReturn(true)
        val sent = mutableListOf<EversenseBasePacket>()
        whenever(callback.writePacket<EversenseBasePacket.Response>(any(), any())).thenAnswer { call ->
            val packet = call.getArgument<EversenseBasePacket>(0)
            sent += packet
            packet.parseResponse()
        }
        val loaded = GlucoseAlarmThresholds(
            1L, 65, 250, 55..69, 181..350, true, AlarmOptions365(doNotDisturb = false, highSnoozeMinutes = 30)
        )

        assertThrows<IllegalArgumentException> {
            callback.writeChangedGlucoseAlarmThresholds(loaded, 65, 250, true, AlarmOptions365(true, 16))
        }
        assertTrue(sent.isEmpty())
        callback.writeChangedGlucoseAlarmThresholds(loaded, 65, 250, true, AlarmOptions365(true, 180))

        assertEquals(listOf(Eversense365Packets.WriteHighGlucoseAlarmRepeat, Eversense365Packets.WriteVibrateMode), sent.map { it.spec.typeId })
        assertEquals(listOf(listOf(180.toByte()), listOf(1.toByte())), sent.map { it.getRequestData().toList() })
    }

    @Test fun usesTheE3RegisterToDisableHighAlarm() {
        val callback = mock<EversenseGattCallback>()
        val sent = mutableListOf<EversenseBasePacket>()
        whenever(callback.writePacket<EversenseBasePacket.Response>(any(), any())).thenAnswer { call ->
            val packet = call.getArgument<EversenseBasePacket>(0)
            sent += packet
            SetSettingGlucoseHighEnablePacket.Response()
        }
        val loaded = GlucoseAlarmThresholds(1L, 65, 250, 60..69, 181..350, true)

        callback.writeChangedGlucoseAlarmThresholds(loaded, 65, 250, false)

        assertEquals(SetSettingGlucoseHighEnablePacket::class, sent.single()::class)
        assertEquals(0.toByte(), sent.single().getRequestData().last())
    }
}
