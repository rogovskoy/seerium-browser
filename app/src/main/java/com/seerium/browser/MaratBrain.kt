package com.seerium.browser

sealed class Command {
    object Greeting : Command()
    object WhoAreYou : Command()
    object Help : Command()
    object Thanks : Command()
    data class Open(val target: String) : Command()
    data class Search(val query: String, val google: Boolean) : Command()
    object NeedQuery : Command()
    object NewTab : Command()
    object CloseTab : Command()
    object CloseAllTabs : Command()
    object Reload : Command()
    object Back : Command()
    object Forward : Command()
    object Home : Command()
    data class Incognito(val enable: Boolean?) : Command()
    data class AdBlock(val enable: Boolean) : Command()
    object ScrollDown : Command()
    object ScrollUp : Command()
    object ScrollBottom : Command()
    object ScrollTop : Command()
    object ReadPage : Command()
    object StopReading : Command()
    data class Unknown(val text: String) : Command()
}

object MaratBrain {

    val quickSites: List<Pair<String, String>> = listOf(
        "YouTube" to "https://youtube.com",
        "ВК" to "https://vk.com",
        "4PDA" to "https://4pda.to",
        "Яндекс" to "https://ya.ru",
        "Google" to "https://google.com",
        "Telegram" to "https://web.telegram.org/k/",
        "Wikipedia" to "https://ru.wikipedia.org"
    )

    val hints: List<String> = listOf(
        "Открой ютуб",
        "Найди погоду в Москве",
        "Загугли рецепт борща",
        "Новая вкладка",
        "Включи инкогнито",
        "Прочитай страницу",
        "Вниз",
        "Что ты умеешь?"
    )

    private val sites: Map<String, String> = mapOf(
        "ютуб" to "youtube.com", "ютюб" to "youtube.com", "youtube" to "youtube.com",
        "вк" to "vk.com", "вконтакте" to "vk.com", "vk" to "vk.com",
        "4пда" to "4pda.to", "форпда" to "4pda.to", "четырепда" to "4pda.to", "4pda" to "4pda.to",
        "яндекс" to "ya.ru", "гугл" to "google.com", "google" to "google.com",
        "телеграм" to "web.telegram.org/k/", "телеграмм" to "web.telegram.org/k/", "телега" to "web.telegram.org/k/",
        "telegram" to "web.telegram.org/k/",
        "ватсап" to "web.whatsapp.com", "вотсап" to "web.whatsapp.com", "whatsapp" to "web.whatsapp.com",
        "википедия" to "ru.wikipedia.org",
        "почта" to "mail.google.com", "гмейл" to "mail.google.com", "gmail" to "mail.google.com",
        "яндекспочта" to "mail.yandex.ru", "майл" to "mail.ru", "маил" to "mail.ru",
        "карты" to "maps.google.com", "яндекскарты" to "yandex.ru/maps",
        "авито" to "avito.ru", "озон" to "ozon.ru", "вайлдберриз" to "wildberries.ru",
        "вайлдберис" to "wildberries.ru", "wildberries" to "wildberries.ru",
        "алиэкспресс" to "aliexpress.com", "хабр" to "habr.com", "habr" to "habr.com",
        "гитхаб" to "github.com", "github" to "github.com",
        "твиттер" to "x.com", "икс" to "x.com", "twitter" to "x.com",
        "инстаграм" to "instagram.com", "instagram" to "instagram.com", "фейсбук" to "facebook.com",
        "рутуб" to "rutube.ru", "rutube" to "rutube.ru", "кинопоиск" to "kinopoisk.ru",
        "одноклассники" to "ok.ru", "госуслуги" to "gosuslugi.ru",
        "сбер" to "sberbank.ru", "сбербанк" to "sberbank.ru",
        "твич" to "twitch.tv", "twitch" to "twitch.tv", "реддит" to "reddit.com", "reddit" to "reddit.com",
        "пикабу" to "pikabu.ru", "дзен" to "dzen.ru", "тикток" to "tiktok.com",
        "нетфликс" to "netflix.com", "чатгпт" to "chatgpt.com", "chatgpt" to "chatgpt.com",
        "клод" to "claude.ai", "claude" to "claude.ai",
        "спотифай" to "open.spotify.com", "стим" to "store.steampowered.com"
    )

    /** Название сайта или домен → https-адрес, либо null. */
    fun resolveSite(raw: String): String? {
        var t = raw.lowercase().replace('ё', 'е').trim()
        t = t.replace(" точка ", ".").replace(" дот ", ".")
        t = t.replace(Regex("^сайт\\s+"), "").trim()
        val compact = t.replace(Regex("\\s+"), "")
        sites[compact]?.let { return "https://$it" }
        val c = compact
            .replace(Regex("\\.ру$"), ".ru")
            .replace(Regex("\\.ком$"), ".com")
            .replace(Regex("\\.нет$"), ".net")
            .replace(Regex("\\.орг$"), ".org")
        if (UrlUtils.isDomain(c)) return "https://$c"
        return null
    }

    private fun normalize(s: String): String =
        s.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}\\s.\\-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun has(t: String, vararg words: String): Boolean = words.any { t.contains(it) }

    private val greetRe = Regex(
        "^(эй |окей |ок |слушай )?(привет|здравствуй|здравствуйте|здорово|добрый день|добрый вечер|доброе утро|хай|салют)(?=\\s|$)\\s*"
    )
    private val wakeRe = Regex("^(эй |окей |ок |слушай )?марат(?=\\s|$)\\s*")
    private val searchRe = Regex(
        "^(найди|найти|найдите|загугли|погугли|гугли|поищи|поищите|ищи|искать|поиск)(?:\\s+(.*))?$"
    )
    private val openRe = Regex(
        "^(открой|открыть|откройте|зайди|заходи|перейди|запусти|включи|покажи|давай)\\s+(?:на |в )?(.+)$"
    )

    fun parse(raw: String): Command {
        var t = normalize(raw)
        if (t.isEmpty()) return Command.Unknown(raw)

        if (greetRe.containsMatchIn(t)) t = greetRe.replace(t, "").trim()
        t = wakeRe.replace(t, "").trim()
        if (t.isEmpty()) return Command.Greeting

        if (has(t, "кто ты", "как тебя зовут", "как тебя звать", "представься")) return Command.WhoAreYou
        if (has(t, "что ты умеешь", "что умеешь", "что ты можешь", "что можешь") ||
            t == "помощь" || t == "справка" || t == "команды"
        ) return Command.Help
        if (t.length < 30 && has(t, "спасибо", "благодарю")) return Command.Thanks

        searchRe.find(t)?.let { m ->
            val verb = m.groupValues[1]
            var q = m.groupValues[2].trim()
            q = q.replace(Regex("^(мне |пожалуйста )+"), "")
                .replace(Regex("^(в интернете|в сети|в гугле|в яндексе|в браузере)\\s*"), "")
                .trim()
            return if (q.isEmpty()) Command.NeedQuery else Command.Search(q, verb.contains("гугл"))
        }

        if (Regex("закр\\S* все вклад").containsMatchIn(t)) return Command.CloseAllTabs
        if (Regex("закр\\S* (эту |текущую |активную )?вклад").containsMatchIn(t)) return Command.CloseTab

        if (t.contains("инкогнито") || t.contains("приватн")) {
            val off = Regex("(выключ|отключ|выйд|убер|закр)").containsMatchIn(t)
            val on = Regex("(включ|перейд|режим|откр|запуст|созда)").containsMatchIn(t)
            return Command.Incognito(if (off) false else if (on) true else null)
        }

        if (Regex("(нов\\S* вклад|созда\\S* вклад|откр\\S* (нов\\S* )?вклад)").containsMatchIn(t)) return Command.NewTab

        if (Regex("(реклам|адблок|adblock|блокиров)").containsMatchIn(t) &&
            Regex("(включ|выключ|отключ)").containsMatchIn(t)
        ) return Command.AdBlock(!Regex("(выключ|отключ)").containsMatchIn(t))

        if (Regex("^(обнови|обновить|перезагрузи|перезагрузить|освежи)(?=\\s|$)").containsMatchIn(t)) return Command.Reload
        if (Regex("(^|\\s)(назад|вернись)(?=\\s|$)").containsMatchIn(t)) return Command.Back
        if (Regex("(^|\\s)вперед(?=\\s|$)").containsMatchIn(t)) return Command.Forward

        if (has(t, "в самый низ", "в конец", "до конца", "в самый конец", "в низ страницы")) return Command.ScrollBottom
        if (has(t, "в самый верх", "в начало", "в самое начало", "наверх")) return Command.ScrollTop
        if (Regex("(^|\\s)(вниз|ниже)(?=\\s|$)").containsMatchIn(t)) return Command.ScrollDown
        if (Regex("(^|\\s)(вверх|выше)(?=\\s|$)").containsMatchIn(t)) return Command.ScrollUp

        if (has(t, "домой", "на главную", "домашн")) return Command.Home
        if (Regex("(прочитай|прочти|почитай|озвучь|читай)(?=\\s|$)").containsMatchIn(t)) return Command.ReadPage
        if (Regex("^(стоп|хватит|замолчи|тихо|помолчи|молчи|перестань)(?=\\s|$)").containsMatchIn(t)) return Command.StopReading

        openRe.find(t)?.let { return Command.Open(it.groupValues[2].trim()) }
        if (resolveSite(t) != null) return Command.Open(t)

        return Command.Unknown(raw)
    }
}
