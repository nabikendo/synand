package io.github.nabikendo.synand.net

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.cardemulation.HostApduService
import android.nfc.tech.IsoDep
import android.os.Bundle
import synand.core.PairingCode

/**
 * Parear encostando (113): o aparelho que mostra o código responde como um cartão, e o que lê faz o papel da
 * maquininha. O código é o mesmo do QR, com a mesma senha que deixa de valer ao sair da tela.
 */
object NfcPairing {
    /** Só tem valor enquanto a tela do código está aberta. */
    @Volatile
    var shown: String? = null

    // "SYNAND" depois de F0, a faixa dos aplicativos sem registro.
    private val AID = byteArrayOf(0xF0.toByte()) + "SYNAND".encodeToByteArray()
    private val SELECT = byteArrayOf(0, 0xA4.toByte(), 4, 0, AID.size.toByte()) + AID + 0
    private val OK = byteArrayOf(0x90.toByte(), 0)
    private val NOTHING = byteArrayOf(0x6A, 0x82.toByte())

    /** Cabe na resposta curta, que todo leitor aceita. */
    private const val PART = 240
    private const val MAX_CODE = 4_000

    /** O lado do cartão: seleção, e depois o código em pedaços a partir da posição pedida. */
    fun answer(command: ByteArray): ByteArray {
        val code = shown?.encodeToByteArray() ?: return NOTHING
        if (command.contentEquals(SELECT)) return OK
        if (command.size != 5 || command[1] != 0xB0.toByte()) return NOTHING
        val from = (command[2].toInt() and 0xFF shl 8) or (command[3].toInt() and 0xFF)
        if (from > code.size) return NOTHING
        return code.copyOfRange(from, minOf(from + PART, code.size)) + OK
    }

    /** O lado da maquininha. null quando o que encostou não é um Synand mostrando o código. */
    fun read(send: (ByteArray) -> ByteArray): PairingCode? {
        if (!send(SELECT).contentEquals(OK)) return null
        var text = ByteArray(0)
        while (text.size <= MAX_CODE) {
            val part = send(byteArrayOf(0, 0xB0.toByte(), (text.size shr 8).toByte(), text.size.toByte(), PART.toByte()))
            if (part.size < 2 || !part.copyOfRange(part.size - 2, part.size).contentEquals(OK)) return null
            text += part.copyOf(part.size - 2)
            if (part.size - 2 < PART) return PairingCode.parse(text.decodeToString())
        }
        return null
    }

    fun isOn(activity: Activity): Boolean = NfcAdapter.getDefaultAdapter(activity)?.isEnabled == true

    /** Só com a tela de ler código aberta: nada que encoste no aparelho pareia sozinho. */
    fun startReading(activity: Activity, onCode: (PairingCode) -> Unit) {
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        NfcAdapter.getDefaultAdapter(activity)?.enableReaderMode(activity, { tag ->
            val code = runCatching {
                IsoDep.get(tag)?.use { card ->
                    card.connect()
                    read(card::transceive)
                }
            }.getOrNull()
            if (code != null) activity.runOnUiThread { onCode(code) }
        }, flags, null)
    }

    fun stopReading(activity: Activity) {
        runCatching { NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity) }
    }
}

class PairingCardService : HostApduService() {
    override fun processCommandApdu(command: ByteArray, extras: Bundle?): ByteArray = NfcPairing.answer(command)

    override fun onDeactivated(reason: Int) = Unit
}
