package com.dbtools.dbeaver.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import com.dbtools.dbeaver.ai.net.AiTransport;

/** Отдаёт заранее заданную последовательность ответов; считает вызовы. */
public final class FakeTransport implements AiTransport {

    private final Deque<Response> queue = new ArrayDeque<>();
    private final List<String> bodies = new ArrayList<>();
    private int calls;

    public FakeTransport(int status, String body) {
        queue.add(new Response(status, body));
    }

    public FakeTransport(int status1, String body1, int status2, String body2) {
        queue.add(new Response(status1, body1));
        queue.add(new Response(status2, body2));
    }

    @Override
    public Response send(String endpoint, String jsonBody, String bearerToken) {
        calls++;
        bodies.add(jsonBody);
        Response next = queue.poll();
        if (next == null) {
            throw new IllegalStateException("FakeTransport исчерпан");
        }
        return next;
    }

    public int calls() {
        return calls;
    }

    public String lastBody() {
        return bodies.isEmpty() ? null : bodies.get(bodies.size() - 1);
    }
}
