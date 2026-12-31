package app.aaps.plugins.eversense.packets

import app.aaps.plugins.eversense.EversenseGattCallback
import app.aaps.plugins.eversense.enums.EversenseE3Memory
import app.aaps.plugins.eversense.packets.e3.E3RegisterPacket
import app.aaps.plugins.eversense.packets.e3.EversenseE3Packets
import app.aaps.plugins.eversense.packets.e3.GetSettingGlucoseHighEnabled
import app.aaps.plugins.eversense.packets.e3.GetSettingGlucoseHighThresholdPacket
import app.aaps.plugins.eversense.packets.e3.GetSettingGlucoseLowThresholdPacket
import app.aaps.plugins.eversense.packets.e3.SetSettingGlucoseHighEnablePacket
import app.aaps.plugins.eversense.packets.e3.SetSettingGlucoseHighThresholdPacket
import app.aaps.plugins.eversense.packets.e3.SetSettingGlucoseLowThresholdPacket
import app.aaps.plugins.eversense.packets.e365.Eversense365Packets
import app.aaps.plugins.eversense.packets.e365.GetPatientSettingsPacket
import app.aaps.plugins.eversense.packets.e365.SetHighGlucoseAlarm365Packet
import app.aaps.plugins.eversense.packets.e365.SetHighGlucoseAlarmEnabled365Packet
import app.aaps.plugins.eversense.packets.e365.SetLowGlucoseAlarm365Packet
import app.aaps.plugins.eversense.packets.e365.SetVibrateMode365Packet
import app.aaps.plugins.eversense.protocol.BinaryFields
import app.aaps.plugins.eversense.protocol.PacketSpec

data class GlucoseAlarmThresholds(
    internal val session: Long,
    val low: Int,
    val high: Int,
    val lowRange: IntRange,
    val highRange: IntRange,
    val highEnabled: Boolean,
    val options365: AlarmOptions365? = null
) {

    fun accepts(newLow: Int, newHigh: Int): Boolean =
        (newLow == low || newLow in lowRange) && (newHigh == high || newHigh in highRange) && newLow < newHigh

    internal fun acceptsOptions(requested: AlarmOptions365?): Boolean {
        val current = options365 ?: return requested == null
        return requested != null && (requested.highSnoozeMinutes == current.highSnoozeMinutes ||
            requested.highSnoozeMinutes in AlarmOptions365.highSnoozeChoices)
    }
}

data class AlarmOptions365(val doNotDisturb: Boolean, val highSnoozeMinutes: Int) {
    companion object {
        val highSnoozeChoices = 15..180 step 15
    }
}

private class WriteHighAlarmSnooze365(private val minutes: Int) : EversenseBasePacket(
    PacketSpec.v2(Eversense365Packets.WriteCommandId, Eversense365Packets.WriteResponseId, Eversense365Packets.WriteHighGlucoseAlarmRepeat)
) {
    override fun getRequestData() = byteArrayOf(minutes.toByte())
    override fun parseResponse() = Response()
    class Response : EversenseBasePacket.Response()
}

private class GetE3GlucoseTarget(register: EversenseE3Memory) : E3RegisterPacket(
    PacketSpec.e3(EversenseE3Packets.ReadTwoByteSerialFlashRegisterCommandId, EversenseE3Packets.ReadTwoByteSerialFlashRegisterResponseId),
    register
) {

    override fun parseResponse(): Response? {
        val start = getStartIndex()
        if (receivedData.size < start + 2) return null
        return Response(BinaryFields.unsigned(receivedData, start, 2).toInt())
    }

    data class Response(val value: Int) : EversenseBasePacket.Response()
}

internal fun EversenseGattCallback.readGlucoseAlarmThresholds(): GlucoseAlarmThresholds {
    val is365 = is365()
    if (is365) {
        val patientSettings = GetPatientSettingsPacket()
        val values = writePacket<GetPatientSettingsPacket.Response>(patientSettings)
        return GlucoseAlarmThresholds(
            session, values.lowGlucoseAlarmInMgDl, values.highGlucoseAlarmInMgDl,
            55..minOf(115, values.lowGlucoseTargetInMgDl - 1), maxOf(125, values.highGlucoseTargetInMgDl + 1)..350,
            values.highGlucoseEnabled,
            AlarmOptions365(doNotDisturb = values.vibrateMode, highSnoozeMinutes = patientSettings.highGlucoseSnoozeMinutes)
        )
    }
    val low = writePacket<GetSettingGlucoseLowThresholdPacket.Response>(GetSettingGlucoseLowThresholdPacket()).threshold
    val high = writePacket<GetSettingGlucoseHighThresholdPacket.Response>(GetSettingGlucoseHighThresholdPacket()).threshold
    val targetLow = writePacket<GetE3GlucoseTarget.Response>(GetE3GlucoseTarget(EversenseE3Memory.PredictiveLowTarget)).value
    val targetHigh = writePacket<GetE3GlucoseTarget.Response>(GetE3GlucoseTarget(EversenseE3Memory.PredictiveHighTarget)).value
    val highEnabled = writePacket<GetSettingGlucoseHighEnabled.Response>(GetSettingGlucoseHighEnabled()).enabled
    return GlucoseAlarmThresholds(session, low, high, 60..minOf(115, targetLow - 1), maxOf(125, targetHigh + 1)..350, highEnabled)
}

internal fun EversenseGattCallback.writeChangedGlucoseAlarmThresholds(
    current: GlucoseAlarmThresholds,
    low: Int,
    high: Int,
    highEnabled: Boolean,
    options365: AlarmOptions365? = current.options365
) {
    require(current.acceptsOptions(options365))
    val is365 = is365()
    if (low != current.low) {
        if (is365) writePacket<SetLowGlucoseAlarm365Packet.Response>(SetLowGlucoseAlarm365Packet(low))
        else writePacket<SetSettingGlucoseLowThresholdPacket.Response>(SetSettingGlucoseLowThresholdPacket(low))
    }
    if (high != current.high) {
        if (is365) writePacket<SetHighGlucoseAlarm365Packet.Response>(SetHighGlucoseAlarm365Packet(high))
        else writePacket<SetSettingGlucoseHighThresholdPacket.Response>(SetSettingGlucoseHighThresholdPacket(high))
    }
    if (highEnabled != current.highEnabled) {
        if (is365) writePacket<SetHighGlucoseAlarmEnabled365Packet.Response>(SetHighGlucoseAlarmEnabled365Packet(highEnabled))
        else writePacket<SetSettingGlucoseHighEnablePacket.Response>(SetSettingGlucoseHighEnablePacket(highEnabled))
    }
    val currentOptions = current.options365
    if (is365 && currentOptions != null && options365 != null) {
        if (options365.highSnoozeMinutes != currentOptions.highSnoozeMinutes) {
            writePacket<WriteHighAlarmSnooze365.Response>(WriteHighAlarmSnooze365(options365.highSnoozeMinutes))
        }
        if (options365.doNotDisturb != currentOptions.doNotDisturb) {
            // The wire flag means do not disturb.
            writePacket<SetVibrateMode365Packet.Response>(SetVibrateMode365Packet(options365.doNotDisturb))
        }
    }
}
