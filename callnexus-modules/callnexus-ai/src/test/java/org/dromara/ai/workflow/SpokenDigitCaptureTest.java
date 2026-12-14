package org.dromara.ai.workflow;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.dromara.ai.workflow.handler.SpokenDigitCapture;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class SpokenDigitCaptureTest {
    @Test
    void usesTheDefaultCollectionPromptWhenNoCustomTextIsConfigured() {
        var config = JsonNodeFactory.instance.objectNode();
        assertThat(SpokenDigitCapture.firstPrompt(config, 8)).isEqualTo("好的，请说出您的8位户号，可以分段说。");
        config.put("collectionPrompt", "  ");
        assertThat(SpokenDigitCapture.firstPrompt(config, 6)).isEqualTo("好的，请说出您的6位户号，可以分段说。");
    }

    @Test
    void supportsFullyCustomCollectionPromptsWithAnOptionalDigitCount() {
        var config = JsonNodeFactory.instance.objectNode().put("collectionPrompt", "  请报您的用户编号。  ");
        assertThat(SpokenDigitCapture.firstPrompt(config, 8)).isEqualTo("请报您的用户编号。");
        config.put("collectionPrompt", "请报{{digitCount}}位户号。");
        assertThat(SpokenDigitCapture.firstPrompt(config, 10)).isEqualTo("请报10位户号。");
    }

    @Test
    void rejectsInvalidCollectionPrompts() {
        var config = JsonNodeFactory.instance.objectNode().put("collectionPrompt", 123);
        assertThatThrownBy(() -> SpokenDigitCapture.firstPrompt(config, 8)).isInstanceOf(ServiceException.class);
        config.put("collectionPrompt", "字".repeat(201));
        assertThatThrownBy(() -> SpokenDigitCapture.firstPrompt(config, 8)).isInstanceOf(ServiceException.class);
    }

    @Test
    void usesSemanticConfirmationOnlyAfterCollectingTheWholeNumberAndMissingTheRules() {
        var state = new SpokenDigitCapture.State("0012", "3456", 0);
        var template = SpokenDigitCapture.confirmationTemplate(JsonNodeFactory.instance.objectNode());
        var calls = new AtomicInteger();
        java.util.function.Predicate<String> classify = text -> {
            calls.incrementAndGet();
            return SpokenDigitCapture.explicitlyConfirmed(text,
                new AiDialogueUnderstandingService.Decision("CONFIRM", .94, "就这个号"));
        };
        for (String text : new String[]{"嗯，嗯", "不对", "对，但最后一位是九", "号码是00123457", "对不对？"}) {
            assertThat(SpokenDigitCapture.accept(state, 8, text, template, Set.of(), classify).digits()).isNull();
        }
        var partial = new SpokenDigitCapture.State("", "0012", 0);
        assertThat(SpokenDigitCapture.accept(partial, 8, "就这个号", template, Set.of(), classify).digits()).isNull();
        assertThat(SpokenDigitCapture.accept(state, 8, "对的", template, Set.of(), classify).digits()).isEqualTo("00123456");
        assertThat(calls.get()).isZero();
        assertThat(SpokenDigitCapture.accept(state, 8, "哎没问题呀，就这个号", template, Set.of(), classify).digits())
            .isEqualTo("00123456");
        assertThat(calls.get()).isEqualTo(1);
        assertThat(SpokenDigitCapture.explicitlyConfirmed("就这个号",
            new AiDialogueUnderstandingService.Decision("CONFIRM", .70, "就这个号"))).isFalse();
        assertThat(SpokenDigitCapture.explicitlyConfirmed("就这个号",
            new AiDialogueUnderstandingService.Decision("CONFIRM", .99, "并非原话"))).isFalse();
        assertThat(SpokenDigitCapture.explicitlyConfirmed("就这个号",
            new AiDialogueUnderstandingService.Decision("UNCLEAR", .99, "就这个号"))).isFalse();
    }
    @Test
    void matchesExtraPhrasesOnlyAsAWholeAndOnlyAfterAllDigitsAreCollected() {
        var config = JsonNodeFactory.instance.objectNode().put("confirmationPhrases", "好的\n就是这个号");
        var phrases = SpokenDigitCapture.extraConfirmations(config);
        var template = SpokenDigitCapture.confirmationTemplate(config);
        var whole = new SpokenDigitCapture.State("0012", "3456", 0);
        assertThat(SpokenDigitCapture.accept(whole, 8, "就是这个号。", template, phrases).digits()).isEqualTo("00123456");
        assertThat(SpokenDigitCapture.accept(whole, 8, "好的，最后一位是九", template, phrases).digits()).isNull();
        assertThat(SpokenDigitCapture.accept(whole, 8, "是的", template, phrases).digits()).isEqualTo("00123456");
        var partial = new SpokenDigitCapture.State("", "0012", 0);
        assertThat(SpokenDigitCapture.accept(partial, 8, "好的", template, phrases).digits()).isNull();
        config.put("confirmationPhrases", "对，但是不对");
        assertThatThrownBy(() -> SpokenDigitCapture.extraConfirmations(config)).isInstanceOf(ServiceException.class);
    }
    @Test
    void usesCustomTemplateForWholeNumberAndRetryWithoutChangingConfirmationRules() {
        var config = JsonNodeFactory.instance.objectNode().put("confirmationPrompt", "我听到的户号是{{digits}}，请问对吗？");
        String template = SpokenDigitCapture.confirmationTemplate(config);
        var first = SpokenDigitCapture.accept(SpokenDigitCapture.State.empty(), 4, "零一", template);
        assertThat(first.prompt()).isEqualTo("您继续。");
        var last = SpokenDigitCapture.accept(first.state(), 4, "二三", template);
        assertThat(last.prompt()).isEqualTo("我听到的户号是零、一、二、三，请问对吗？");
        assertThat(last.digits()).isNull();
        assertThat(SpokenDigitCapture.accept(last.state(), 4, "嗯", template).prompt()).isEqualTo(last.prompt());
        assertThat(SpokenDigitCapture.accept(last.state(), 4, "对", template).digits()).isEqualTo("0123");
    }

    @Test
    void acceptsBlankTemplateButRequiresExactlyOneTokenWhenConfigured() {
        var config = JsonNodeFactory.instance.objectNode().put("confirmationPrompt", " ");
        assertThat(SpokenDigitCapture.confirmationTemplate(config)).isEqualTo("完整数字是{{digits}}，对吗？");
        for (String text : new String[]{"请确认", "{{digits}}{{digits}}", "a".repeat(200) + "{{digits}}"}) {
            config.put("confirmationPrompt", text);
            assertThatThrownBy(() -> SpokenDigitCapture.confirmationTemplate(config)).isInstanceOf(ServiceException.class);
        }
    }
    @Test
    void acceptsRepeatedAffirmationsFromAsrButNotMixedOrFillerOnlySpeech() {
        var state = new SpokenDigitCapture.State("0012", "3456", 0);
        for (String input : new String[]{"对的", "对的对的", "是的。\n对的。\n对的。", "对。\n对。\n对的。"}) {
            assertThat(SpokenDigitCapture.accept(state, 8, input).digits()).isEqualTo("00123456");
        }
        for (String input : new String[]{"对，但是不对", "对的。不对。", "嗯", "对，最后一位是九"}) {
            assertThat(SpokenDigitCapture.accept(state, 8, input).digits()).isNull();
        }
    }
    @Test
    void accumulatesSegmentsWithoutConfirmationAndOnlyReturnsDigitsAfterWholeConfirmation() {
        var first = SpokenDigitCapture.accept(SpokenDigitCapture.State.empty(), 8, "零零一二。");
        assertThat(first.prompt()).isEqualTo("您继续。");
        assertThat(first.digits()).isNull();
        var filler = SpokenDigitCapture.accept(first.state(), 8, "嗯");
        assertThat(filler.state()).isEqualTo(first.state());
        var last = SpokenDigitCapture.accept(filler.state(), 8, "３４五六");
        assertThat(last.digits()).isNull();
        assertThat(last.prompt()).contains("完整数字是零、零、一、二、三、四、五、六");
        var done = SpokenDigitCapture.accept(last.state(), 8, "确认");
        assertThat(done.branch()).isEqualTo("SUCCESS");
        assertThat(done.digits()).isEqualTo("00123456");
        var rejected = SpokenDigitCapture.accept(last.state(), 8, "不对");
        assertThat(rejected.state().confirmed()).isEmpty();
        assertThat(rejected.state().pending()).isEmpty();
    }

    @Test
    void rejectsPartialSegmentWithoutLosingEarlierConfirmation() {
        var previous = new SpokenDigitCapture.State("0012", "", 0);
        var wrong = SpokenDigitCapture.accept(previous, 8, "三五");
        var retry = SpokenDigitCapture.accept(wrong.state(), 8, "不对");
        assertThat(retry.state().confirmed()).isEqualTo("0012");
        assertThat(retry.state().pending()).isEmpty();
        var invalid = SpokenDigitCapture.accept(retry.state(), 8, "我的号");
        assertThat(SpokenDigitCapture.accept(invalid.state(), 8, "仍然听不清").branch()).isEqualTo("TIMEOUT");
    }

    @Test
    void extractsDigitsFromMixedSpeechWithoutSavingBeforeConfirmation() {
        var first = SpokenDigitCapture.accept(SpokenDigitCapture.State.empty(), 8, "等一下，我的号码是零零一两，旁边有点吵。");
        assertThat(first.state().pending()).isEqualTo("0012");
        assertThat(first.prompt()).isEqualTo("您继续。");
        var last = SpokenDigitCapture.accept(first.state(), 8, "接着是３４，那个，五六。");
        assertThat(last.digits()).isNull();
        assertThat(last.prompt()).isEqualTo("完整数字是零、零、一、二、三、四、五、六，对吗？");
        assertThat(SpokenDigitCapture.accept(last.state(), 8, "对的").digits()).isEqualTo("00123456");
    }

    @Test
    void doesNotGuessWhichDigitsToKeepAndResetsRetryCountOnProgress() {
        var state = new SpokenDigitCapture.State("", "0012", 0);
        var overflow = SpokenDigitCapture.accept(state, 8, "3456，背景还有个七");
        assertThat(overflow.state().pending()).isEqualTo("0012");
        assertThat(overflow.prompt()).contains("剩下的4位数字");
        var noDigits = SpokenDigitCapture.accept(overflow.state(), 8, "稍等一下，我说一遍。");
        assertThat(noDigits.state().retries()).isEqualTo(2);
        var valid = SpokenDigitCapture.accept(noDigits.state(), 8, "接着是三");
        assertThat(valid.state().pending()).isEqualTo("3");
        assertThat(valid.state().retries()).isZero();
        assertThat(SpokenDigitCapture.accept(valid.state(), 8, "没听清楚").branch()).isNull();
    }
}
