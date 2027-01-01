import java.util.List;

public class PreviaDeInscricao {
    public static void main(String[] args) {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Doação de livros", 1);
        hub.addShift("tarde", "Doação de livros", 2);
        var prioridades = List.of("manha", "tarde");

        var previa = hub.previewFirstAvailable(prioridades, "pessoa-1");
        System.out.println("Turno na prévia: " + previa.id());

        hub.enroll("manha", "pessoa-2");
        var confirmacao = hub.enrollFirstAvailable(prioridades, "pessoa-1");
        System.out.println("Turno confirmado: " + confirmacao.id());

        hub.addShift("noite", "Doação de livros", 2);
        var grupo = List.of("pessoa-3", "pessoa-4");
        var prioridadesGrupo = List.of("manha", "tarde", "noite");
        var previaGrupo = hub.previewGroupFirstAvailable(prioridadesGrupo, grupo);
        System.out.println("Turno na prévia do grupo: " + previaGrupo.id());
        var confirmadoGrupo = hub.enrollGroupFirstAvailable(prioridadesGrupo, grupo);
        System.out.println("Turno confirmado do grupo: " + confirmadoGrupo.id());
        var ajustados = hub.resizeShifts(List.of(
            new VolunteerHub.CapacityChange("manha", 3),
            new VolunteerHub.CapacityChange("noite", 4)));
        System.out.println("Capacidades ajustadas: " + ajustados.size());
        var panorama = hub.groupAvailability(2);
        System.out.println("Grupos teoricos de 2: " + panorama.possibleGroups());
    }
}
