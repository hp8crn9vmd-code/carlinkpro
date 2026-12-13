// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro.sdk

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import carlinkpro.*
import carlinkpro.Phase as EnginePhase
import java.net.Inet4Address
import org.aionlink.iccoa.UsbAccessoryIdentity
import org.aionlink.projection.UibcEvent
import org.aionlink.projection.WfdFormats

internal fun accepts(accessory: UsbAccessory) = UsbAccessoryIdentity.isObservedIccoa(
    accessory.manufacturer, accessory.model, accessory.version)

class Routes(private val authorize: (Route) -> Grant?, private val options: SessionOptions = SessionOptions()) {
    fun usb(manager: UsbManager, accessory: UsbAccessory): Endpoint {
        require(accepts(accessory))
        return endpoint(Mode.USB_ONLY) { openAccessory(manager, accessory) }
    }

    /** A pre-authorized reverse tunnel to an ICCOA USB mux peer, never an adbd endpoint. */
    fun debug(mode: Mode, port: Int): Endpoint {
        require(mode == Mode.USB_DEBUGGING || mode == Mode.WIRELESS_DEBUGGING)
        require(port in 1..65535)
        return endpoint(mode) {
            val socket = it.tunnel(port)
            UsbRoute(socket.getInputStream(), socket.getOutputStream(), socket)
        }
    }

    fun wireless(context: Context, device: BluetoothDevice, accessPointPeer: Inet4Address? = null,
                 consentToAnonymized: Boolean = false, bootstrap: () -> Grant?) = endpoint(Mode.WIRELESS) {
        val link = WirelessLink(context.applicationContext, device, consentToAnonymized, accessPointPeer, bootstrap)
        it.own { link.close() }
        link.route()
    }

    fun wireless(context: Context, target: WirelessTarget, accessPointPeer: Inet4Address? = null,
                 consentToAnonymized: Boolean = false, bootstrap: () -> Grant?) =
        wireless(context, target.device, accessPointPeer, consentToAnonymized, bootstrap)

    /** A known receiver on an already approved network. */
    fun wireless(peer: Inet4Address, bind: (java.net.Socket) -> Unit = {}) =
        endpoint(Mode.WIRELESS) { Route(peer, bind = bind) }

    internal fun endpoint(mode: Mode, open: (Attempt) -> Route) = Endpoint(mode) { run ->
        val engine = PhoneEngine({ open(run) }, authorize, retries = 0, onPhase = {
            when (it) {
                EnginePhase.CONFIRMED_SENT -> run.phase(Phase.NEGOTIATING)
                EnginePhase.CONTROL -> run.phase(Phase.CONNECTED)
                else -> Unit
            }
        }, onTouch = { input ->
            run.signal {
                when (input) {
                    is UibcEvent.Key -> onKey(input.keyCode, input.action, input.metaState)
                    is UibcEvent.Touch -> {
                        val format = run.output?.format
                        onTouch(Touch(input.action, input.width.takeIf { it > 0 } ?: format?.width ?: 0,
                            input.height.takeIf { it > 0 } ?: format?.height ?: 0,
                            input.pointers.map { Point(it.id, it.x, it.y) }))
                    }
                }
            }
        }, onIdr = { run.signal { onKeyFrameRequest() } }, options = options) { stream ->
            val m = stream.mode
            val audio = when {
                stream.aac -> Audio.AAC_ADTS
                stream.lpcm -> Audio.PCM16_LE
                else -> Audio.NONE
            }
            val format = Format(m.width, m.height, m.fps, WfdFormats.videoBitrate(m.width, m.height, m.fps),
                if (m.profile == 1) Avc.CONSTRAINED_BASELINE else Avc.CONSTRAINED_HIGH,
                audio, if (audio == Audio.NONE) 0 else 48000)
            val headers = java.util.concurrent.atomic.AtomicReference(ByteArray(0))
            run.publish(Output(format, run, headers::set, { data, time, key ->
                val csd = headers.get()
                if (stream.isActive) {
                    stream.video(if (key && csd.isNotEmpty()) csd + data else data, time, key)
                    true
                } else false
            }, { packet, time ->
                if (stream.isActive) {
                    if (stream.aac) stream.audio(packet, time) else stream.pcm16Le(packet, time)
                    true
                } else false
            }))
        }
        run.own { engine.close() }
        when (engine.run()) {
            End.CANCELLED -> Reason.CANCELLED
            End.DENIED -> Reason.DENIED
            End.REJECTED -> Reason.REJECTED
            End.PAIR_AGAIN_REQUIRED -> Reason.PAIR_AGAIN
            End.APPROVAL_REQUIRED -> Reason.APPROVAL_REQUIRED
            End.INVALID -> Reason.INVALID
            End.DISCONNECTED -> Reason.DISCONNECTED
            End.LOST -> Reason.LOST
            End.TIMEOUT -> Reason.TIMEOUT
            End.LOCAL_ERROR -> Reason.ERROR
        }
    }
}
