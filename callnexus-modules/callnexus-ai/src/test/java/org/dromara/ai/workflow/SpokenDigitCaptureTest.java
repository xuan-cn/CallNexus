package org.dromara.ai.workflow;

import org.dromara.ai.workflow.handler.SpokenDigitCapture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class SpokenDigitCaptureTest {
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
