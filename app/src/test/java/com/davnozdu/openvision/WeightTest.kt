package com.davnozdu.openvision

import com.davnozdu.openvision.text.FollowUp
import com.davnozdu.openvision.text.Weight
import org.junit.Assert.assertEquals
import org.junit.Test

class WeightTest {
    @Test fun lightQuestionsAreAnsweredAtOnce() {
        for (q in listOf("Где находится Прага?", "Сколько там жителей?", "Кто написал «Войну и мир»?", "Какая завтра погода?", "Как сказать по-чешски спасибо?",
            "Когда построили Карлов мост?", "Что такое фотосинтез?", "Курс доллара", "Коротко сравни Прагу и Брно", "Как сделать фото?")) assertEquals(q, false, Weight.deep(q))
    }

    @Test fun hardQuestionsAreThoughtOver() {
        for (q in listOf("Сравни ипотеку и аренду", "Сделай анализ рынка редких монет", "Стоит ли покупать электромобиль?", "Что мне лучше выбрать, газ или насос?",
            "Объясни, почему упал рынок", "Найди и разбери исследования о кофе", "Какие плюсы и минусы у солнечных батарей?")) assertEquals(q, true, Weight.deep(q))
    }

    @Test fun whatFollowsAHardOneIsHardToo() {
        assertEquals(true, Weight.deep("А если взять подешевле?", true))
        assertEquals(false, Weight.deep("А если взять подешевле?", false))
        assertEquals(false, Weight.deep("Сколько это стоит?", true))
    }

    @Test fun theTalkEndsByAWord() {
        for (t in listOf("Спасибо", "Всё, спасибо", "Понятно, спасибо большое", "Нет, всё", "Стоп", "Больше ничего не надо", "Конец связи", "Хорошо")) assertEquals(t, true, FollowUp.closes(t))
        for (t in listOf("Не понял", "Это не всё", "Больше", "А почему?", "Это хорошо для здоровья?", "Не понятно")) assertEquals(t, false, FollowUp.closes(t))
    }

    @Test fun othersNearbyAreNotAnswered() {
        for (t in listOf("А сколько там жителей", "А в Брно?", "Расскажи подробнее", "Сделай фото")) assertEquals(t, true, FollowUp.meant(t))
        for (t in listOf("Мы вчера ходили в магазин", "Да я уже иду домой", "Возьми хлеб")) assertEquals(t, false, FollowUp.meant(t))
    }
}
