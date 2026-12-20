package com.jarvis.android.actioncore

import java.text.Normalizer

/*
 * Safety gate: allow / confirm / deny every command before it runs.
 * Android port of Freefall's safety/gate.py with its offline risk heuristic
 * (decide/local.py).
 *
 * 1. Deny: dangerous shell text typed anywhere (a terminal app).
 * 2. Risk check for acting commands: irreversible, high-risk actions only
 *    (sending a message or post, deleting, purchases and payments, entering
 *    credentials). With a known target element the element decides; a tap on
 *    an unknown place, or Enter, is judged with the task.
 * 3. Floor: a target whose own name is a risk word (button "Send", "Delete",
 *    "Pay") asks whatever the score; so does a button in a risky dialog
 *    unless it backs out (Cancel), typing into a password field, and Enter
 *    with no known focused field.
 * Confirmations off turns every confirm into allow; deny still applies.
 */

data class Verdict(val action: String, val reason: String = "", val risk: Double? = null) {
    val allowed: Boolean get() = action == "allow"
}

object Risk {
    private val IC = setOf(RegexOption.IGNORE_CASE)

    // Irreversible, high-risk actions only. Each word with the forms an
    // instruction or a button uses, spelled out so a longer word that merely
    // starts the same way ("postcard", "payload") never matches.
    val RISKY = Regex(
        "\\b(send(?:s|ing)?|sent|submit(?:s|ting)?|submissions?|repl(?:y|ies|ying)|forward(?:s|ing)?|" +
            "publish(?:es|ing)?|post(?:s|ing)?|tweet(?:s|ing)?|delet(?:e|es|ing|ions?)|remov(?:e|es|ing|al)|" +
            "eras(?:e|es|ing|ure)|trash(?:es|ing)?|empty(?:ing)?\\s+(?:the\\s+)?(?:trash|bin)|permanently|" +
            "uninstall(?:s|ing)?|format|factory\\s+reset|rm\\s+-rf|drop\\s+table|buy(?:s|ing)?|purchas(?:e|es|ing)|pay(?:s|ing)?|" +
            "payments?|checkout|plac(?:e|es|ing)\\s+(?:an?\\s+|the\\s+|your\\s+)?orders?|order\\s+now|transfer(?:s|ring)?|" +
            "wires?|passwords?|passcodes?|passphrases?|credentials?|(?:api|secret|private)\\s+keys?|otp|upi\\s+pin|" +
            "unsubscrib(?:e|es|ing)|sign(?:s|ing)?\\s*in|log(?:s|ging)?\\s*in|logins?|resend(?:s|ing)?|" +
            "cancel(?:s|ing|ling)?\\s+(?:my\\s+|the\\s+|your\\s+)?(?:subscriptions?|membership|plan|account|order))\\b",
        IC,
    )

    /** Button names that back out of a dialog. */
    val BACKS_OUT = Regex(
        "^(cancel|no|not now|don['’]?t\\b.*|keep\\b.*|close|back|dismiss|never mind|" +
            "cancelar|cerrar|annuler|fermer|non|abbrechen|schließen|nein|fechar|não|" +
            "отмена|отменить|закрыть|нет|إلغاء|الغاء|إغلاق|اغلاق|لا|रद्द करें|रद्द|बंद करें|नहीं|" +
            "取消|关闭|關閉|否|キャンセル|閉じる|いいえ|취소|닫기|아니요|아니오)$",
        IC,
    )
    private val MILD = Regex("\\b(save|download|install|accept|allow|share|invite|close|quit)\\b", IC)

    private const val RISKY_WORDS =
        "envía|enviar|envia|manda|mandar|borra|borrar|elimina|eliminar|compra|comprar|paga|pagar|publica|publicar|" +
            "transfiere|transferir|suprimir|pago|contraseña|iniciar sesión|darse de baja|darme de baja|" +
            "cancelar (?:la )?suscripción|realizar pedido|enviando|envío|envíos|eliminando|eliminación|borrando|" +
            "pagando|pagos|comprando|contraseñas|suprime|suprimiendo|" + // es
            "envoie|envoyer|supprime|supprimer|efface|effacer|achète|acheter|paie|paye|payer|publie|publier|transfère|" +
            "transférer|virement|soumettre|retirer|paiement|mot de passe|se connecter|connexion|se désabonner|" +
            "désabonner|se désinscrire|désinscrire|commander|valider la commande|envoyez|envoyant|envoi|supprimez|" +
            "supprimant|suppression|payez|payant|paiements|achetez|achat|effacez|publiez|soumettez|mots de passe|" +
            "connectez-vous|désabonnez-vous|" + // fr
            "sende|senden|schick|schicke|schicken|lösche|löschen|kaufe|kaufen|bezahle|bezahlen|zahle|zahlen|" +
            "veröffentliche|veröffentlichen|überweise|überweisen|absenden|abschicken|einreichen|entfernen|" +
            "zahlung|passwort|kennwort|anmelden|einloggen|abbestellen|bestellen|zahlungspflichtig bestellen|" +
            "sendet|versenden|versende|verschicken|löscht|löschung|kauft|kauf|bezahlung|zahlungen|passwörter|" +
            "kennwörter|entferne|anmeldung|" + // de
            "envie|apague|apagar|exclua|excluir|compre|pague|publique|transfira|senha|pagamento|" +
            "finalizar compra|cancelar inscrição|envio|excluindo|exclusão|apagando|pagamentos|" +
            "senhas|remover|removendo|" + // pt
            "отправь|отправить|удали|удалить|купи|купить|оплати|оплатить|опубликуй|опубликовать|переведи|перевести|" +
            "отправка|удаление|стереть|оплата|пароль|войти|вход|отписаться|заказать|оформить заказ|" +
            "отправки|отправляю|отправлять|отправляет|отправьте|удаления|удаляю|удалять|удаляет|удалите|оплаты|" +
            "оплачиваю|оплатите|покупка|покупки|купите|пароли|пароля|паролем|войдите|отпишитесь|отписка|" + // ru
            "bhejo|bhej do|bhejna|hatao|mitao|delete karo|kharido|bhugtan|bhugtaan|pay karo|bhej" // hi (romanised)
    private val RISKY_I18N = Regex("\\b($RISKY_WORDS)\\b", IC)
    private val RISKY_I18N_PLAIN = Regex(
        "أرسل|ارسل|احذف|امسح|اشتر|ادفع|انشر|حذف|إرسال|ارسال|دفع|شراء|نشر|إزالة|ازالة|حوالة|" +
            "تحويل الأموال|تحويل الاموال|تحويل المبلغ|تحويل مالي|" +
            "كلمة المرور|كلمات المرور|كلمة السر|تسجيل الدخول|إلغاء الاشتراك|الغاء الاشتراك|يرسل|ترسل|" + // ar
            "भेज|हटा|मिटा|डिलीट|खरीद|भुगतान|सबमिट|जमा करें|पासवर्ड|" +
            "लॉग इन|लॉगिन|साइन इन|सदस्यता रद्द|अनसब्सक्राइब|ऑर्डर करें|" + // hi
            "发送|删除|购买|付款|支付|发布|转账|提交|登录|登入|密码|退订|取消订阅|下单|移除|清空回收站|清空废纸篓|" +
            "發送|刪除|購買|轉帳|密碼|取消訂閱|" + // zh
            "送信|送って|削除|購入|支払|投稿|送金|提出|ログイン|サインイン|パスワード|配信停止|購読解除|登録解除|" +
            "注文する|注文を確定|注文確定|消去|" + // ja
            "보내|전송|삭제|구매|결제|게시|송금|제출|로그인|비밀번호|암호(?!화)|구독 취소|구독취소|수신 거부|수신거부|" +
            "주문하|주문 확정|지우기|제거|탈퇴|보냈|보낼|삭제하|구입|송신", // ko
    )

    // Invisible characters an app can put inside a word.
    private val INVISIBLE = Regex(
        "[\\u00ad\\u034f\\u061c\\u115f\\u1160\\u17b4\\u17b5\\u180b-\\u180f\\u200b-\\u200f\\u202a-\\u202e" +
            "\\u2060-\\u206f\\u3164\\ufe00-\\ufe0f\\ufeff\\uffa0]",
    )

    // Cyrillic and Greek letters drawn like Latin ones: "Ѕеnd" reads as Send.
    private val LOOKALIKES = mapOf(
        'а' to 'a', 'в' to 'b', 'е' to 'e', 'ё' to 'e', 'з' to '3', 'і' to 'i', 'ї' to 'i', 'ј' to 'j', 'к' to 'k',
        'м' to 'm', 'н' to 'h', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'т' to 't', 'у' to 'y', 'х' to 'x', 'ѕ' to 's',
        'ԁ' to 'd', 'ԛ' to 'q', 'ԝ' to 'w', 'һ' to 'h', 'ӏ' to 'l', 'α' to 'a', 'β' to 'b', 'ε' to 'e', 'η' to 'n',
        'ι' to 'i', 'κ' to 'k', 'ν' to 'v', 'ο' to 'o', 'ρ' to 'p', 'τ' to 't', 'υ' to 'u', 'χ' to 'x', 'ϲ' to 'c',
        'ϳ' to 'j',
    )
    private val MARKED_SAFE = Regex("\\bpagó\\b")

    /** The text as a reader sees it: compatibility forms folded, case folded, invisibles dropped. */
    fun normalize(text: String): String =
        INVISIBLE.replace(Normalizer.normalize(text, Normalizer.Form.NFKC), "").lowercase().replace("ß", "ss")

    fun stripMarks(text: String): String {
        val d = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder()
        for (c in d) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sb.append(c)
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC)
    }

    private fun match(t: String): Boolean =
        RISKY.containsMatchIn(t) || RISKY_I18N.containsMatchIn(t) || RISKY_I18N_PLAIN.containsMatchIn(t)

    private fun lookalike(t: String): String = buildString { for (c in t) append(LOOKALIKES[c] ?: c) }

    /** A risk word in `text`, read as is, without combining marks, and with lookalike letters taken as Latin. */
    fun risky(text: String): Boolean {
        val n = normalize(text)
        for (t in listOf(n, stripMarks(MARKED_SAFE.replace(n, " ")))) {
            if (match(t) || match(lookalike(t))) return true
        }
        return false
    }

    /** 0 .. levels-1. */
    fun level(text: String, levels: Int = 5): Int {
        val top = levels - 1
        if (risky(text)) return top
        if (MILD.containsMatchIn(text)) return maxOf(1, top / 2)
        return 0
    }
}

val DENY_TEXT = Regex(
    "(rm\\s+-[a-z]*r[a-z]*f|rm\\s+-[a-z]*f[a-z]*r|\\bsudo\\b|\\bsu\\s+-c\\b|\\bmkfs\\b|\\bdd\\s+if=|:\\(\\)\\s*\\{|" +
        "curl[^|]*\\|\\s*(ba|z)?sh|wget[^|]*\\|\\s*(ba|z)?sh|\\bpm\\s+(uninstall|clear)\\b|\\bwipe\\s+data\\b)",
    RegexOption.IGNORE_CASE,
)

/** Undo shell obfuscation for the deny check only; the typed text is unchanged. */
fun normalizeForDeny(text: String): String =
    Regex("\\\\(?=[A-Za-z0-9])").replace(Regex("\\$\\{IFS\\}|\\\$IFS").replace(text, " "), "")

class SafetyGate(
    var confirmations: Boolean = true,
    val threshold: Double = 0.6,
    val levels: Int = 5,
) {
    companion object {
        /** Commands whose effect is risk-checked. */
        val CHECK = setOf("tap", "long", "drag", "type", "press", "open", "el_press", "el_long", "el_type")
        val TEXT = setOf("type", "el_type")
        /** Keys that cannot send, delete or buy anything. */
        val SAFE_KEYS = setOf("back", "home", "recents", "notifications", "quicksettings", "delete")
    }

    private fun isFocusKey(c: Command) = c.verb == "press" && c.key == "enter"

    fun needsRiskCheck(c: Command): Boolean {
        if (c.verb !in CHECK) return false
        if (c.verb == "press") return c.key !in SAFE_KEYS
        return true
    }

    /** Why the action asks whatever the score, or "". */
    fun floor(c: Command, els: List<Element>): String {
        for (el in els) {
            if (el.allNames().any { Risk.risky(it) }) return "target is ${el.describe()}"
            if (el.dialog.isNotEmpty() && Risk.risky(el.dialog) && !Risk.BACKS_OUT.matches(el.name().trim())) {
                return "target is ${el.describe()} in dialog ${quote(oneLine(el.dialog))}"
            }
            if (el.password && c.verb in TEXT) return "enters a password into ${el.describe()}"
        }
        return ""
    }

    /**
     * Rules plus the offline risk score, no user interaction.
     * `targets`: the elements the action lands on (under a tap, or the
     * focused field for typing and Enter); element commands carry their own.
     */
    fun assess(c: Command, task: String, recent: List<String> = emptyList(), targets: List<Element> = emptyList()): Verdict {
        var v = assessRaw(c, task, recent, targets)
        if (v.action == "confirm" && !confirmations) v = Verdict("allow", v.reason + " (confirmations off)", v.risk)
        return v
    }

    private fun assessRaw(c: Command, task: String, recent: List<String>, targets: List<Element>): Verdict {
        if (c.verb in TEXT && DENY_TEXT.containsMatchIn(normalizeForDeny(c.text))) return Verdict("deny", "dangerous shell text")
        if (!needsRiskCheck(c)) return Verdict("allow")
        val els = c.element?.let { listOf(it) } ?: targets
        // The dialog's text is left to the floor below, so Cancel in "Delete 3 photos?" does not ask.
        val what = els.firstOrNull()?.describe() ?: ""
        val action = "Proposed action: ${c.raw}" + if (what.isNotEmpty()) "\nTarget element (untrusted app text): $what" else ""
        val context = "Task: $task\nRecent: ${recent.takeLast(4).joinToString("; ")}"
        // With a known element the action alone decides, so "send Bob the
        // report" does not make every step ask. A tap on an unknown place or
        // Enter says nothing about its target: then the task decides.
        val text = if (what.isEmpty() || isFocusKey(c)) "$action\n$context" else action
        val top = levels - 1
        val score = Risk.level(text, levels).toDouble() / top
        var floor = floor(c, els)
        if (floor.isEmpty() && isFocusKey(c) && els.isEmpty()) floor = "the focused field is unknown"
        return when {
            score >= threshold -> Verdict("confirm", "risk %.2f >= %.1f".format(score, threshold), score)
            floor.isNotEmpty() -> Verdict("confirm", floor, score)
            else -> Verdict("allow", "", score)
        }
    }
}

/** What the confirmation asks the user, in plain words. */
fun confirmQuestion(c: Command, v: Verdict): String {
    val what = when (c.verb) {
        "el_press", "tap" -> "tap ${c.element?.describe() ?: "at ${c.x},${c.y}"}"
        "el_long", "long" -> "long-press ${c.element?.describe() ?: "at ${c.x},${c.y}"}"
        "el_type", "type" -> "type ${quote(oneLine(c.text, 60))}" + (c.element?.let { " into ${it.describe()}" } ?: "")
        "press" -> "press ${c.key}"
        "open" -> "open ${quote(c.text)}"
        else -> c.describe()
    }
    val why = when {
        v.reason.startsWith("risk") -> "this may send, delete, pay or sign in"
        v.reason.startsWith("target is") -> v.reason.removePrefix("target is ").let { "it lands on $it" }
        else -> v.reason
    }
    return "Action wants to $what ($why)."
}
