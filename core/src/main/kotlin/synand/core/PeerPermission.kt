package synand.core

/** O que um aparelho pareado pode fazer aqui sem ninguém confirmar. Cada um tem as suas; a escolha é só deste lado. */
enum class PeerPermission {
    /** Abrir apps e mudar ajustes fora de uma sessão. */
    COMMAND,

    /** Ver e baixar o que está na gaveta daqui. */
    READ_DRAWER,

    /** Guardar arquivos na gaveta daqui, como faz o backup de fotos. */
    ADD_TO_DRAWER;

    companion object {
        /** Quem pareia começa podendo só guardar: é o que o backup usa, e não mostra nem apaga nada. */
        val DEFAULT = setOf(ADD_TO_DRAWER)
    }
}

/** Resposta a um pedido que chegou de um aparelho pareado. */
sealed interface FeatureRule {
    /** Livre, ou com opção própria: chamar atenção (ajuda, alarme, tocar) precisa funcionar sempre. */
    data object Free : FeatureRule

    /** Só com a permissão; [inSession]: quem já controla a tela numa sessão aceita também pode. */
    data class Needs(val permission: PeerPermission, val inSession: Boolean) : FeatureRule

    /** Só a pessoa que está com o aparelho faz. */
    data object Never : FeatureRule
}

private val COMMANDS = setOf(
    "app-list", "kiosk", "second-screen", "ir", "ir-learn", "wifi-qr", "barcode",
    "brightness-ambient", "airplane-sync", "battery-saver-sync", "voice-cmd",
)

/** Tarefas que só chamam a atenção de quem está perto: tocar e vibrar. */
private val ATTENTION_TASKS = setOf(3L, 4L)

fun featureRule(feature: Message.Feature): FeatureRule = when (feature.kind) {
    "drawer-remove" -> FeatureRule.Never
    "drawer-list", "drawer-get" -> FeatureRule.Needs(PeerPermission.READ_DRAWER, inSession = false)
    "drawer-add", "drawer-part", "scan-batch" -> FeatureRule.Needs(PeerPermission.ADD_TO_DRAWER, inSession = false)
    "task" -> if (feature.a in ATTENTION_TASKS) FeatureRule.Free else FeatureRule.Needs(PeerPermission.COMMAND, inSession = true)
    // 2 com b=1 só encerra a sessão; o resto mexe no aparelho quando o tempo acaba.
    "timer-end" -> if (feature.a == 2L && feature.b == 1L) FeatureRule.Free else FeatureRule.Needs(PeerPermission.COMMAND, inSession = true)
    in COMMANDS -> FeatureRule.Needs(PeerPermission.COMMAND, inSession = true)
    else -> FeatureRule.Free
}

fun FeatureRule.allows(permissions: Set<PeerPermission>, controlling: Boolean): Boolean = when (this) {
    FeatureRule.Free -> true
    is FeatureRule.Needs -> permission in permissions || (inSession && controlling)
    FeatureRule.Never -> false
}
