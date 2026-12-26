import java.util.Comparator;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A read-only loopback demonstration backed by the same Java domain as the CLI. */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
public class VolunteerHttpDemo {
    public static void main(String[] args) {
        application().run(args);
    }

    static SpringApplication application() {
        var app = new SpringApplication(VolunteerHttpDemo.class);
        app.setDefaultProperties(Map.of("server.address", "127.0.0.1"));
        return app;
    }

    @Bean
    VolunteerHub demoHub() {
        var hub = new VolunteerHub();
        hub.addShift("livros-manha", "Doação de livros", 4);
        hub.addShift("livros-tarde", "Doação de livros", 2);
        hub.addShift("horta", "Horta comunitária", 6);
        return hub;
    }

    @RestController
    static final class ShiftController {
        private final VolunteerHub hub;

        ShiftController(VolunteerHub hub) {
            this.hub = hub;
        }

        @GetMapping("/api/acoes/capacidade")
        VolunteerHub.ActionCapacity capacity(@RequestParam(name = "acao") String acao,
                HttpServletRequest request) {
            requireSingleValues(request, "acao");
            try {
                return hub.capacityForAction(acao);
            } catch (IllegalArgumentException error) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ação inválida", error);
            }
        }

        // Spring can coerce repeated String parameters into one comma-separated value,
        // which is also a legitimate action name. Check raw decoded multiplicity first.
        private static void requireSingleValues(HttpServletRequest request, String... names) {
            for (String name : names) {
                String[] values = request.getParameterValues(name);
                if (values != null && values.length != 1) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Filtro repetido: " + name);
                }
            }
        }

        record ActionSummary(String action, int shifts, int capacity, int enrolled, int available) {}

        private static int summaryInteger(String input, int fallback, int min, int max, String field) {
            if (input == null) return fallback;
            try {
                if (!input.matches("[0-9]{1,10}")) throw new NumberFormatException();
                int value = Integer.parseInt(input);
                if (value < min || value > max) throw new NumberFormatException();
                return value;
            } catch (NumberFormatException error) {
                String message = field.equals("minimo") ? "Informe um mínimo de vagas inteiro e não negativo."
                        : "Parâmetro inválido: " + field;
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
            }
        }

        @GetMapping("/api/acoes/resumo")
        List<ActionSummary> actionSummary(
                @RequestParam(name = "minimo", required = false) String minimo,
                @RequestParam(name = "pagina", required = false) String pagina,
                @RequestParam(name = "limite", required = false) String limite,
                @RequestParam(name = "ordenar", required = false) String ordenar,
                HttpServletRequest request) {
            requireSingleValues(request, "minimo", "pagina", "limite", "ordenar");
            int requiredPlaces = summaryInteger(minimo, 0, 0, Integer.MAX_VALUE, "minimo");
            int page = summaryInteger(pagina, 1, 1, Integer.MAX_VALUE, "pagina");
            int size = summaryInteger(limite, Integer.MAX_VALUE, 1, 1000, "limite");
            if (pagina != null && limite == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe limite ao solicitar uma página.");
            }
            long offset = (page - 1L) * size;
            if (ordenar != null && !ordenar.equals("vagas")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Parâmetro inválido: ordenar");
            }
            var entries = hub.capacityByAction().entrySet().stream()
                    .filter(entry -> entry.getValue().available() >= requiredPlaces);
            if (ordenar != null) {
                // Stream sorting is stable: ties retain registration order.
                entries = entries.sorted(Comparator.comparingInt(
                        (Map.Entry<String, VolunteerHub.ActionCapacity> entry) -> entry.getValue().available())
                        .reversed());
            }
            return entries.skip(offset)
                    .limit(size)
                    .map(entry -> {
                        var totals = entry.getValue();
                        return new ActionSummary(entry.getKey(), totals.shifts(), totals.capacity(),
                                totals.enrolled(), totals.available());
                    }).toList();
        }

        @GetMapping("/api/turnos/capacidade")
        VolunteerHub.CapacityOverview overview(HttpServletRequest request) {
            if (!request.getParameterMap().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Consulta geral não aceita filtros.");
            }
            return hub.capacityOverview();
        }

        @GetMapping("/api/turnos/por-id/{id}")
        VolunteerHub.ShiftView byId(@PathVariable("id") String id) {
            try {
                return hub.findShift(id).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "Turno não encontrado"));
            } catch (IllegalArgumentException error) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Identificador inválido", error);
            }
        }

        @GetMapping("/api/turnos/disponiveis")
        List<VolunteerHub.ShiftView> available(
                @RequestParam(name = "acao", required = false) String acao,
                @RequestParam(name = "minimo", required = false) String minimo,
                HttpServletRequest request) {
            requireSingleValues(request, "acao", "minimo");
            try {
                int minimum = minimo == null ? 1 : Integer.parseInt(minimo.strip());
                return acao == null ? hub.listAvailableShifts(minimum)
                        : hub.listAvailableShifts(acao, minimum);
            } catch (IllegalArgumentException error) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Filtro inválido", error);
            }
        }
    }
}
