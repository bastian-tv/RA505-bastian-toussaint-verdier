package com.example.demo.compat;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@Order(-110)
class LegacyResponseFilter extends OncePerRequestFilter {
    private static final Set<String> RESOURCES = Set.of("players", "fixtures", "participations", "statistiques", "fixtureSheet");
    private final JsonMapper json;

    LegacyResponseFilter(JsonMapper json) {
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path.equals("/verify_user") || path.equals("/verify_token")) return false;
        String[] segments = path.split("/", 3);
        String root = segments.length > 1 ? segments[1] : "";
        return !"php".equalsIgnoreCase(request.getHeader("X-R505-Contract"))
                || !RESOURCES.contains(root);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var buffer = new LegacyResponse(response);
        chain.doFilter(request, buffer);
        int status = buffer.getStatus();
        byte[] bytes = buffer.getContentAsByteArray();
        JsonNode body = bytes.length == 0 ? null : json.readTree(bytes);
        String message = "success";
        if (status >= 400) {
            message = body != null && body.path("message").isString() ? body.path("message").asString()
                    : buffer.reason != null ? buffer.reason : HttpStatus.valueOf(status).getReasonPhrase();
            body = null;
        } else {
            adapt(body, request.getServletPath());
            if (request.getServletPath().endsWith("/complete") && body != null && body.isBoolean()) {
                body = json.getNodeFactory().stringNode(body.asString());
            }
            if (request.getMethod().equals("POST") && status == 201 && body != null && body.isIntegralNumber()) {
                body = json.getNodeFactory().stringNode(body.asString());
            }
        }
        var envelope = json.createObjectNode().put("status_code", status).put("status_message", message);
        envelope.set("data", body);
        buffer.resetBuffer();
        buffer.setContentType("application/json;charset=UTF-8");
        buffer.getOutputStream().write(json.writeValueAsBytes(envelope));
        buffer.copyBodyToResponse();
    }

    private void adapt(JsonNode body, String path) {
        if (body == null) return;
        if (body.isArray()) {
            body.forEach(item -> adapt(item, path));
        } else if (body instanceof ObjectNode object) {
            if (path.startsWith("/participations/")) {
                var fixtureId = object.path("fixture").path("id");
                var playerId = object.path("player").path("idPlayer");
                object.set("fixtureId", fixtureId);
                object.set("playerId", playerId.isMissingNode() ? json.getNodeFactory().nullNode()
                        : json.getNodeFactory().stringNode(playerId.asString()));
                object.remove("fixture");
                object.remove("player");
                stringifyId(object, "id", "participationId");
                var position = com.example.demo.model.Position.valueOf(object.path("position").asString());
                object.put("position", position.getJerseyNumber());
            } else if (path.endsWith("/comments")) {
                object.put("playerId", object.path("player").path("idPlayer").asString());
                object.remove("player");
                stringifyId(object, "id", "commentId");
            } else if (path.equals("/players") || path.startsWith("/players/")) {
                stringifyId(object, "idPlayer", "playerId");
                object.put("statut", frenchStatus(object.remove("status")));
            } else if (path.equals("/fixtures") || path.startsWith("/fixtures/")) {
                stringifyId(object, "id", "id");
                String time = object.path("time").asString("");
                object.put("hour", time.length() >= 5 ? time.substring(0, 5) : time);
                object.remove("time");
                object.set("nameOpponent", object.remove("opposant"));
                object.set("atHome", object.remove("domicile"));
            } else if (path.startsWith("/statistiques/players/")) {
                object.put("statut", frenchStatus(object.get("statut")));
            }
        }
    }

    private String frenchStatus(JsonNode value) {
        if (value == null || value.isNull()) return null;
        return Map.of("Available", "Disponible", "Injured", "Blessé", "Suspended", "Suspendu")
                .getOrDefault(value.asString(), value.asString());
    }

    private void stringifyId(ObjectNode object, String from, String to) {
        var id = object.remove(from);
        if (id != null) object.put(to, id.asString());
    }

    private static final class LegacyResponse extends ContentCachingResponseWrapper {
        private String reason;

        LegacyResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void sendError(int status, String message) {
            setStatus(status);
            reason = message;
        }

        @Override
        public void sendError(int status) {
            setStatus(status);
        }
    }
}
