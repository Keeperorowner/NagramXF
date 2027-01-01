package tw.nekomimi.nekogram.parts

import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*

fun postPollTrans(media: TLRPC.TL_messageMediaPoll, poll: TLGen_Poll) {
    poll.translatedQuestion = media.poll.translatedQuestion
    poll.answers.forEach { answer ->
        val answerF = media.poll.answers.find { it.text.text == answer.text.text }
        if (answerF != null) {
            answer.translatedText = answerF.translatedText
        }
    }
}
