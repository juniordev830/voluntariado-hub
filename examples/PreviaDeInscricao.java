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
    }
}
