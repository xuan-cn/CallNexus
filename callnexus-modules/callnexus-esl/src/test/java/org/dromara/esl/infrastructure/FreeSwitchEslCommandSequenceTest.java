package org.dromara.esl.infrastructure;

import org.dromara.call.domain.EslEndpoint;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class FreeSwitchEslCommandSequenceTest {
    @Test
    void usesOneAuthenticationAndSendsCommandsInOrder() throws Exception {
        assertEquals(List.of("auth test-only", "api setup", "api recognize"), exercise("+OK"));
    }

    @Test
    void doesNotStartRecognitionAfterParameterSetupFails() throws Exception {
        assertEquals(List.of("auth test-only", "api setup"), exercise("-ERR invalid parameter"));
    }

    @Test
    void stopsSpeechOnTheCustomerLegUsingTheDialplanApplication() throws Exception {
        String uuid = "00000000-0000-4000-8000-000000000002";
        var commands = exchange("+OK", endpoint -> new FreeSwitchEslCommandGateway().stopSpeechRecognition(endpoint, uuid));
        assertEquals(List.of("auth test-only", "api uuid_broadcast " + uuid + " detect_speech::stop aleg"), commands);
    }

    @Test
    void monitorCallsSupervisorAndDisablesKeypadIntervention() throws Exception {
        String target = "00000000-0000-4000-8000-000000000002";
        var commands = exchange("+OK", endpoint -> new FreeSwitchEslCommandGateway().originateMonitor(
            endpoint, "call-1", "00000000-0000-4000-8000-000000000001", "1001", target, "1002"));
        assertEquals(2, commands.size());
        String command = commands.get(1);
        assertTrue(command.contains("eavesdrop_enable_dtmf=false"));
        assertTrue(command.contains("user/1001@"));
        assertTrue(command.endsWith(" &eavesdrop(" + target + ")"));
    }

    private List<String> exercise(String setupReply) throws Exception {
        return exchange(setupReply, endpoint -> {
            var gateway = new FreeSwitchEslCommandGateway();
            var commands = List.of("api setup", "api recognize");
            if (setupReply.startsWith("-ERR")) {
                assertThrows(ServiceException.class, () -> gateway.sendRawCommands(endpoint, commands));
            } else {
                gateway.sendRawCommands(endpoint, commands);
            }
        });
    }

    private List<String> exchange(String setupReply, Consumer<EslEndpoint> send) throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(3000);
            var remote = CompletableFuture.supplyAsync(() -> {
                try (var socket = listener.accept()) {
                    socket.setSoTimeout(3000);
                    var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    var output = socket.getOutputStream();
                    output.write("Content-Type: auth/request\n\n".getBytes(StandardCharsets.UTF_8));
                    var commands = new ArrayList<String>();
                    commands.add(readCommand(input));
                    output.write("Content-Type: command/reply\nReply-Text: +OK accepted\n\n".getBytes(StandardCharsets.UTF_8));
                    commands.add(readCommand(input));
                    output.write(("Content-Type: api/response\nContent-Length: " + setupReply.length() + "\n\n" + setupReply)
                        .getBytes(StandardCharsets.UTF_8));
                    String next = readCommand(input);
                    if (next != null) {
                        commands.add(next);
                        output.write("Content-Type: api/response\nContent-Length: 3\n\n+OK".getBytes(StandardCharsets.UTF_8));
                    }
                    return commands;
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            });
            send.accept(new EslEndpoint(listener.getInetAddress().getHostAddress(), listener.getLocalPort(), "test-only", "localhost"));
            return remote.get(5, TimeUnit.SECONDS);
        }
    }

    private String readCommand(BufferedReader input) throws Exception {
        String command = input.readLine();
        if (command != null) assertEquals("", input.readLine());
        return command;
    }
}
