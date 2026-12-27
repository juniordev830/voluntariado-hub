import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class VolunteerHttpDemoTest {
    @Test
    void servesSyntheticAvailabilityAndDoesNotAllowMutation() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            assertEquals("127.0.0.1", app.getEnvironment().getProperty("server.address"));
            var base = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/turnos/disponiveis";
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var initial = send(client, base, "GET");
            assertEquals(200, initial.statusCode());
            assertTrue(initial.headers().firstValue("Content-Type").orElse("").contains("application/json"));

            var json = JsonMapper.builder().build();
            assertEquals(List.of("livros-manha", "livros-tarde", "horta"), ids(json.readTree(initial.body())));
            var filtered = send(client, base + "?acao=Doa%C3%A7%C3%A3o%20de%20livros&minimo=3", "GET");
            assertEquals(200, filtered.statusCode());
            var matching = json.readTree(filtered.body());
            assertEquals(List.of("livros-manha"), ids(matching));
            assertEquals(4, matching.get(0).get("available").asInt());
            var pasted = send(client,
                base + "?acao=%C2%A0Doa%C3%A7%C3%A3o%20de%20livros%E2%80%AF&minimo=3", "GET");
            assertEquals(200, pasted.statusCode());
            assertEquals(matching, json.readTree(pasted.body()));

            var empty = send(client, base + "?minimo=7", "GET");
            assertEquals(200, empty.statusCode());
            assertEquals(List.of(), ids(json.readTree(empty.body())));
            for (var query : List.of("?minimo=0", "?minimo=-1", "?minimo=10001", "?minimo=2147483648",
                    "?minimo=texto", "?minimo=", "?minimo=%20", "?minimo=1&minimo=2", "?acao=%20",
                    "?acao=Acao%E2%80%A8Falsa", "?acao=%E2%80%8FNome", "?acao=%E2%80%8B", "?acao=%EF%B8%8F", "?acao=%CC%81", "?acao=%E2%83%9D", "?acao=%E0%A4%83")) {
                assertEquals(400, send(client, base + query, "GET").statusCode());
            }
            assertEquals(405, send(client, base, "POST").statusCode());
            assertEquals(initial.body(), send(client, base, "GET").body());
            assertEquals(initial.body(), send(client, base + "?minimo=1", "GET").body());
            assertEquals(initial.body(), send(client, base + "?minimo=%201%20", "GET").body());
            assertEquals(List.of(), ids(json.readTree(send(client, base + "?minimo=10000", "GET").body())));
        }
    }

    @Test
    void servesCapacityTotalsForOneActionWithoutChangingTheDemo() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/acoes/capacidade";
            var matching = endpoint + "?acao=%20Doa%C3%A7%C3%A3o%20de%20livros%20";
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var mapper = JsonMapper.builder().build();

            var response = send(client, matching, "GET");
            assertEquals(200, response.statusCode());
            assertEquals(mapper.readTree("""
                    {"shifts":2,"capacity":6,"enrolled":0,"available":6}
                    """), mapper.readTree(response.body()));

            var pasted = send(client,
                endpoint + "?acao=%E2%80%87Doa%C3%A7%C3%A3o%20de%20livros%C2%A0", "GET");
            assertEquals(200, pasted.statusCode());
            assertEquals(mapper.readTree(response.body()), mapper.readTree(pasted.body()));

            var absent = send(client, endpoint + "?acao=Ausente", "GET");
            assertEquals(200, absent.statusCode());
            assertEquals(mapper.readTree("""
                    {"shifts":0,"capacity":0,"enrolled":0,"available":0}
                    """), mapper.readTree(absent.body()));

            assertEquals(400, send(client, endpoint, "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=%20", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=%C2%A0%E2%80%AF", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=Acao%E2%80%A9Falsa", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=Nome%D8%9C", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=%E2%80%8D", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?acao=%CD%8F", "GET").statusCode());
            for (var mark : List.of("%CC%81", "%E2%83%9D", "%E0%A4%83")) {
                assertEquals(400, send(client, endpoint + "?acao=" + mark, "GET").statusCode());
            }
            assertEquals(405, send(client, matching, "POST").statusCode());
            assertEquals(response.body(), send(client, matching, "GET").body());
        }
    }

    @Test
    void summarizesCanonicallyEquivalentActionNamesWithOriginalLabel() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var hub = app.getBean(VolunteerHub.class);
            hub.addShift("livros-extra", "Doac\u0327a\u0303o de livros", 3);
            var base = "http://127.0.0.1:" + app.getWebServer().getPort();
            var client = HttpClient.newHttpClient();
            var mapper = JsonMapper.builder().build();

            var response = send(client, base + "/api/acoes/resumo", "GET");
            assertEquals(200, response.statusCode());
            var summary = mapper.readTree(response.body());
            assertEquals(2, summary.size());
            assertEquals(mapper.readTree("""
                    {"action":"Doação de livros","shifts":3,"capacity":9,"enrolled":0,"available":9}
                    """), summary.get(0));
            var lookup = send(client,
                base + "/api/acoes/capacidade?acao=Doac%CC%A7a%CC%83o%20de%20livros", "GET");
            assertEquals(200, lookup.statusCode());
            assertEquals(mapper.readTree("""
                    {"shifts":3,"capacity":9,"enrolled":0,"available":9}
                    """), mapper.readTree(lookup.body()));
        }
    }

    @Test
    void summarizesEveryActionInRegistrationOrderWithoutParticipantDetails() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var base = "http://127.0.0.1:" + app.getWebServer().getPort();
            var endpoint = base + "/api/acoes/resumo";
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var mapper = JsonMapper.builder().build();
            var hub = app.getBean(VolunteerHub.class);

            // One action is completely full; the other remains open.
            hub.enrollGroup("livros-manha", List.of("fixture-a", "fixture-b", "fixture-c", "fixture-d"));
            hub.enrollGroup("livros-tarde", List.of("fixture-e", "fixture-f"));
            var first = send(client, endpoint, "GET");
            assertEquals(200, first.statusCode());
            assertEquals(mapper.readTree("""
                    [
                      {"action":"Doação de livros","shifts":2,"capacity":6,"enrolled":6,"available":0},
                      {"action":"Horta comunitária","shifts":1,"capacity":6,"enrolled":0,"available":6}
                    ]
                    """), mapper.readTree(first.body()));
            assertEquals(first.body(), send(client, endpoint + "?minimo=0", "GET").body());
            var sorted = send(client, endpoint + "?ordenar=vagas&limite=1", "GET");
            assertEquals(200, sorted.statusCode());
            assertEquals(mapper.readTree(first.body()).get(1), mapper.readTree(sorted.body()).get(0));
            var sortedSecond = send(client, endpoint + "?ordenar=vagas&pagina=2&limite=1", "GET");
            assertEquals(mapper.readTree(first.body()).get(0), mapper.readTree(sortedSecond.body()).get(0));
            var sortedFiltered = send(client, endpoint + "?ordenar=vagas&minimo=1&pagina=2&limite=1", "GET");
            assertEquals(0, mapper.readTree(sortedFiltered.body()).size());
            assertEquals(400, send(client, endpoint + "?ordenar=", "GET").statusCode());
            assertEquals(400, send(client, endpoint + "?ordenar=action", "GET").statusCode());
            var available = send(client, endpoint + "?minimo=6", "GET");
            assertEquals(200, available.statusCode());
            assertEquals(1, mapper.readTree(available.body()).size());
            assertEquals(mapper.readTree(first.body()).get(1), mapper.readTree(available.body()).get(0));
            assertEquals(0, mapper.readTree(send(client, endpoint + "?minimo=7", "GET").body()).size());
            for (var invalid : List.of("", "-1", "texto", "2147483648")) {
                assertEquals(400, send(client, endpoint + "?minimo=" + invalid, "GET").statusCode());
            }
            var page = send(client, endpoint + "?pagina=1&limite=1&minimo=1", "GET");
            assertEquals(200, page.statusCode());
            assertEquals(mapper.readTree(available.body()), mapper.readTree(page.body()));
            assertEquals(mapper.readTree(first.body()).get(0),
                    mapper.readTree(send(client, endpoint + "?limite=1", "GET").body()).get(0));
            var nextPage = send(client, endpoint + "?pagina=2&limite=1", "GET");
            assertEquals(200, nextPage.statusCode());
            assertEquals(mapper.readTree(available.body()), mapper.readTree(nextPage.body()));
            var beyond = send(client, endpoint + "?pagina=2147483647&limite=1000", "GET");
            assertEquals(200, beyond.statusCode());
            assertEquals(0, mapper.readTree(beyond.body()).size());
            for (var invalid : List.of("pagina=0", "pagina=", "pagina=2147483648", "limite=0", "limite=1001", "pagina=1")) {
                assertEquals(400, send(client, endpoint + "?" + invalid, "GET").statusCode());
            }
            assertEquals(405, send(client, endpoint, "POST").statusCode());
            assertEquals(first.body(), send(client, endpoint, "GET").body());

            hub.cancel("livros-manha", "fixture-a");
            var next = send(client, endpoint, "GET");
            assertEquals(200, next.statusCode());
            assertEquals(mapper.readTree("""
                    [
                      {"action":"Doação de livros","shifts":2,"capacity":6,"enrolled":5,"available":1},
                      {"action":"Horta comunitária","shifts":1,"capacity":6,"enrolled":0,"available":6}
                    ]
                    """), mapper.readTree(next.body()));
        }
    }

    @Test
    void looksUpKnownShiftByIdEvenWhenItBecomesFull() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var base = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/turnos";
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var mapper = JsonMapper.builder().build();
            var endpoint = base + "/por-id/livros-tarde";
            var summaries = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/acoes/resumo";
            assertEquals(send(client, summaries, "GET").body(),
                    send(client, summaries + "?ordenar=vagas", "GET").body());

            var initial = send(client, endpoint, "GET");
            assertEquals(200, initial.statusCode());
            assertEquals(mapper.readTree("""
                    {"id":"livros-tarde","action":"Doação de livros","capacity":2,"enrolled":0,"available":2}
                    """), mapper.readTree(initial.body()));

            var hub = app.getBean(VolunteerHub.class);
            hub.enroll("livros-tarde", "fixture-a");
            hub.enroll("livros-tarde", "fixture-b");
            var full = send(client, endpoint, "GET");
            assertEquals(200, full.statusCode());
            assertEquals(mapper.readTree("""
                    {"id":"livros-tarde","action":"Doação de livros","capacity":2,"enrolled":2,"available":0}
                    """), mapper.readTree(full.body()));
            var available = send(client, base + "/disponiveis", "GET");
            assertEquals(List.of("livros-manha", "horta"), ids(mapper.readTree(available.body())));

            assertEquals(404, send(client, base + "/por-id/ausente", "GET").statusCode());
            assertEquals(400, send(client, base + "/por-id/nome%20invalido", "GET").statusCode());
            assertEquals(405, send(client, endpoint, "POST").statusCode());
            assertEquals(full.body(), send(client, endpoint, "GET").body());
        }
    }

    @Test
    void rejectsRepeatedScalarFiltersWithoutConflatingLiteralCommas() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var client = HttpClient.newHttpClient();
            var mapper = JsonMapper.builder().build();
            var hub = app.getBean(VolunteerHub.class);
            hub.addShift("virgula", "A,B", 2);
            var base = "http://127.0.0.1:" + app.getWebServer().getPort();
            for (var endpoint : List.of("/api/turnos/disponiveis", "/api/acoes/capacidade")) {
                var single = send(client, base + endpoint + "?acao=A%2CB", "GET");
                assertEquals(200, single.statusCode());
                assertEquals(400, send(client, base + endpoint + "?acao=A&acao=B", "GET").statusCode());
                assertEquals(400, send(client, base + endpoint + "?acao=A&%61cao=B", "GET").statusCode());
                assertEquals(400, send(client, base + endpoint + "?acao=A%2CB&acao=A%2CB", "GET").statusCode());
                assertEquals(single.body(), send(client, base + endpoint + "?acao=A%2CB", "GET").body());
            }
            assertEquals(List.of("virgula"), ids(mapper.readTree(send(client,
                    base + "/api/turnos/disponiveis?acao=A%2CB", "GET").body())));
            assertEquals(2, mapper.readTree(send(client,
                    base + "/api/acoes/capacidade?acao=A%2CB", "GET").body()).get("available").asInt());
            assertEquals(400, send(client, base + "/api/acoes/resumo?minimo=1&minimo=2", "GET").statusCode());
            assertEquals(400, send(client, base + "/api/acoes/resumo?limite=1&limite=1", "GET").statusCode());
            assertEquals(400, send(client, base + "/api/acoes/resumo?ordenar=vagas&ordenar=vagas", "GET").statusCode());
        }
    }

    @Test
    void servesWholeCatalogTotalsOnly() throws Exception {
        try (var app = (ServletWebServerApplicationContext) VolunteerHttpDemo.application()
                .run("--server.port=0", "--spring.main.banner-mode=off")) {
            var hub = app.getBean(VolunteerHub.class);
            hub.enrollGroup("livros-tarde", List.of("fixture-a", "fixture-b"));
            hub.enroll("horta", "fixture-a");
            var endpoint = "http://127.0.0.1:" + app.getWebServer().getPort() + "/api/turnos/capacidade";
            var client = HttpClient.newHttpClient();
            var mapper = JsonMapper.builder().build();
            var initial = send(client, endpoint, "GET");
            assertEquals(200, initial.statusCode());
            assertEquals(mapper.readTree("""
                    {"shifts":3,"fullShifts":1,"capacity":12,"enrolled":3,"available":9}
                    """), mapper.readTree(initial.body()));
            assertEquals(400, send(client, endpoint + "?minimo=1", "GET").statusCode());
            assertEquals(405, send(client, endpoint, "POST").statusCode());
            assertEquals(initial.body(), send(client, endpoint, "GET").body());
            hub.cancel("livros-tarde", "fixture-a");
            assertEquals(mapper.readTree("""
                    {"shifts":3,"fullShifts":0,"capacity":12,"enrolled":2,"available":10}
                    """), mapper.readTree(send(client, endpoint, "GET").body()));
        }
    }

    private static List<String> ids(JsonNode shifts) {
        List<String> ids = new ArrayList<>();
        shifts.forEach(shift -> ids.add(shift.get("id").asString()));
        return ids;
    }

    private static HttpResponse<String> send(HttpClient client, String uri, String method) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(uri)).timeout(Duration.ofSeconds(5))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
