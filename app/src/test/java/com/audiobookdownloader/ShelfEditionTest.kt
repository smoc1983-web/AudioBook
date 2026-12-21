package com.audiobookdownloader

import org.junit.Assert.*
import org.junit.Test

class ShelfEditionTest {
    private val url="https://pda.izib.uk/art123"
    private val card=BookLink("Сборник. Том 2",url,narrator="Иван Петров")
    private val selected=AbBookOpen(card,url)

    @Test fun anonymousBookAndMarkedDemoKeepTheirIdentity(){
        assertNull(abEditionProblem(selected,url,card.title,"","Петров Иван"))
        val demo=card.title+" (ознакомительный фрагмент)"
        assertNull(abEditionProblem(selected,url,demo,"",preview=true))
        assertNotNull(abEditionProblem(selected,url,demo,""))
        assertNotNull(abEditionProblem(selected,url,"Сборник. Том 3","","Иван Петров"))
        assertNotNull(abEditionProblem(selected,url,card.title,"","Другой Чтец"))
        assertNotNull(abEditionProblem(selected,url,"",""))
    }

    @Test fun staleCardAndDirectLinkCannotSilentlySwitchBooks(){
        val moved="https://pda.izib.uk/art456"
        assertNotNull(abEditionProblem(selected,url,"Другая книга",""))
        assertNotNull(abEditionProblem(selected,moved,card.title,""))
        val known=AbBookOpen(card.copy(author="Автор"),url)
        assertNull(abEditionProblem(known,moved,card.title,"Автор","Петров Иван"))
        assertNotNull(abEditionProblem(known,url,card.title,"Другой автор"))
        val direct=AbBookOpen(BookLink("",url),url,direct=true)
        assertNull(abEditionProblem(direct,url,card.title,""))
        assertNotNull(abEditionProblem(direct,moved,card.title,""))
        assertNotNull(abEditionProblem(direct.copy(direct=false),url,card.title,""))
    }

    @Test fun oldSidebarLabelRequiresExactWorkPerformerAndAddress(){
        val link="https://akniga.org/qa-work"
        val old=BookLink("Автор – Роман 2 Чтец 7",link)
        val request=AbBookOpen(old,link)
        assertNull(abEditionProblem(request,link,"Роман 2","Автор","Чтец"))
        assertNotNull(abEditionProblem(request,link,"Роман","Автор","Чтец"))
        assertNotNull(abEditionProblem(request,link,"Роман 2","Автор","Другой"))
        assertNotNull(abEditionProblem(request,link+"-3","Роман 2","Автор","Чтец"))
    }

    @Test fun searchAuthorPrefixNeedsIndependentConfirmation(){
        for(dash in listOf(" – "," — "," - ")){
            val selected=AbBookOpen(BookLink("Бирс Амброз"+dash+"Чикамога 2",url),url)
            assertNull(abEditionProblem(selected,url,"Чикамога 2","Бирс Амброз"))
            assertNotNull(abEditionProblem(selected,url,"Чикамога 2","Другой автор"))
            assertNotNull(abEditionProblem(selected,url,"Чикамога 2",""))
            assertNotNull(abEditionProblem(selected,url,"Чикамога 3","Бирс Амброз"))
        }
    }
}
