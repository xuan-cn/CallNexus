package org.dromara.ai.service;

import org.dromara.ai.service.model.GuidedCallPolicy;

import java.util.concurrent.ScheduledFuture;

final class GuidedClosing {
    record Plan(int sequence, long generation, boolean ask, int retries, String media) {}

    private volatile Plan plan;
    private ScheduledFuture<?> timer;

    Plan current() { return plan; }

    synchronized void onSpeechStart(boolean playing) {
        // Once the question has finished, waiting for an ASR final is not silence.
        if (!playing && plan != null && plan.ask()) cancel();
    }

    synchronized void cancel() {
        plan = null;
        if (timer != null) timer.cancel(false);
        timer = null;
    }

    synchronized void arm(Plan expected, ScheduledFuture<?> future) {
        if (plan != expected) {
            if (future != null) future.cancel(false);
            return;
        }
        if (timer != null) timer.cancel(false);
        timer = future;
    }

    synchronized boolean claim(Plan expected) {
        if (plan != expected || expected == null) return false;
        cancel();
        return true;
    }

    synchronized String stage(GuidedCallPolicy policy, GuidedCallPolicy.Mode mode, int sequence, long generation,
                              String answer, boolean finished, int retries, String media) {
        cancel();
        if (!policy.autoEnd() || mode == GuidedCallPolicy.Mode.OFF) return answer;
        boolean ask = mode == GuidedCallPolicy.Mode.ASK || mode == GuidedCallPolicy.Mode.SMART && !finished;
        plan = new Plan(sequence, generation, ask, retries, ask ? null : media);
        String suffix = ask ? policy.question() : media == null ? policy.farewell() : "";
        if (answer.endsWith(suffix)) return answer;
        return answer + (answer.isEmpty() || answer.matches("(?s).*[。！？.!?]$") ? "" : "。") + suffix;
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replaceAll("[\\p{P}\\s\\p{Zs}\\uFFFD]+", "");
    }

    static boolean asksMore(String reply, String configured) {
        String text = normalized(reply);
        String question = normalized(configured);
        return !question.isEmpty() && text.endsWith(question)
            || text.matches(".*(?:还需要办理什么|还需要什么帮助|还有(?:什么|其他)(?:需要(?:我)?(?:帮忙|帮助|办理)的|问题|需求|业务)(?:吗|呢)?)");
    }

    static boolean claimsRegistration(String reply) {
        return normalized(reply).matches(".*(?:已(?:经)?(?:为您|帮您|给您)?(?:登记|受理|提交|派单|建单|记录好)|(?:登记|报修|工单)(?:成功|完成|已提交|已生成)).*");
    }

    static boolean asksTicketReview(String reply) {
        return normalized(reply).matches(".*(?:请核对一下联系地址|这些信息正确吗|以上信息是否正确|确认按以上信息登记).*");
    }

    static boolean farewell(String speech) {
        return speech != null && !speech.matches("(?s).*[?？].*")
            && normalized(speech).matches("(?:嗯|好的?|那|谢谢您?){0,3}(?:再见|拜拜|挂了|就这样吧)(?:了|啊|吧|再见|拜拜)?");
    }

    static boolean explicitEnd(String speech, boolean askedMore) {
        if (speech == null || speech.matches("(?s).*[?？].*")) return false;
        String text = normalized(speech);
        return farewell(speech) || text.matches("(?:嗯|好的?|那|谢谢您?)?(?:没有其他(?:问题|需求)了?|就这样吧?|再见|拜拜|挂了)(?:谢谢(?:你|您)?)?(?:再见)?")
            || askedMore && text.matches("(?:嗯|好的?|那)?(?:没有了?|没了|不用了?|不需要了?)(?:谢谢(?:你|您)?)?(?:再见)?");
    }

    static boolean endEvidence(String speech, String quote) {
        return speech != null && normalized(speech).equals(normalized(quote))
            && !speech.matches("(?s).*[?？].*")
            && (explicitEnd(speech, false) || normalized(speech).matches("(?:嗯|好的?|那)?(?:没别的|没有别的|没事了)(?:了|问题了)?(?:谢谢您?)?"));
    }
}
