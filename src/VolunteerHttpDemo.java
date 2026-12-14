import java.util.List;
import java.util.Map;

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
        VolunteerHub.ActionCapacity capacity(@RequestParam(name = "acao") String acao) {
            try {
                return hub.capacityForAction(acao);
            } catch (IllegalArgumentException error) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ação inválida", error);
            }
        }

        record ActionSummary(String action, int shifts, int capacity, int enrolled, int available) {}

        @GetMapping("/api/acoes/resumo")
        List<ActionSummary> actionSummary(@RequestParam(name = "minimo", required = false) String minimo) {
            int minimum = 0;
            if (minimo != null) {
                try {
                    if (!minimo.matches("[0-9]{1,10}")) throw new NumberFormatException();
                    minimum = Integer.parseInt(minimo);
                } catch (NumberFormatException error) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe um mínimo de vagas inteiro e não negativo.");
                }
            }
            int requiredPlaces = minimum;
            return hub.capacityByAction().entrySet().stream()
                    .filter(entry -> entry.getValue().available() >= requiredPlaces)
                    .map(entry -> {
                        var totals = entry.getValue();
                        return new ActionSummary(entry.getKey(), totals.shifts(), totals.capacity(),
                                totals.enrolled(), totals.available());
                    }).toList();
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
                @RequestParam(name = "minimo", defaultValue = "1") int minimo) {
            try {
                return acao == null ? hub.listAvailableShifts(minimo)
                        : hub.listAvailableShifts(acao, minimo);
            } catch (IllegalArgumentException error) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Filtro inválido", error);
            }
        }
    }
}
