package org.dromara.ai.service;

import org.dromara.ai.mapper.AiTicketDraftMapper;
import org.dromara.ai.service.model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class GuidedConsultationGuardTest {
    @Test
    void repeatedEndCannotInsertWhenDraftExistsOrIntakeIsSaved() {
        var mapper = mock(AiTicketDraftMapper.class);
        var service = new GuidedVoiceDraftService(null, mapper, null, null, null, null, null, null, null);
        var intake = new GuidedIntake(new AiTicketTemplateContext(null, null, "test", List.of()));
        var setup = new GuidedVoiceDraftService.Setup(1L, null, intake);
        var candidate = new GuidedTurnDecision(GuidedTurnDecision.Action.CHAT, "答复", Map.of(), "咨询", "已答复", null, "simple");
        assertTrue(AiRealtimeMrcpEventService.consultationEndAllowsRetention("CHANNEL_HANGUP"));
        assertTrue(AiRealtimeMrcpEventService.isConsultationReply(candidate));
        when(mapper.exists(any())).thenReturn(true);
        assertNull(service.retainConsultation(setup, "test", 1L, candidate, true));
        assertNull(service.retainConsultation(setup, "test", 1L, candidate, true));
        intake.markSaved();
        assertNull(service.retainConsultation(setup, "test", 1L, candidate, true));
        verify(mapper, times(2)).exists(any());
        verifyNoMoreInteractions(mapper);
    }
}
