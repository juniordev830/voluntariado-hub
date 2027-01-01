import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class VolunteerHubTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void fails(Class<? extends Exception> type, Runnable action) {
        try {
            action.run();
            throw new AssertionError("Era esperada uma excecao: " + type.getSimpleName());
        } catch (Exception error) {
            if (!type.isInstance(error)) throw new AssertionError("Excecao incorreta", error);
        }
    }

    private static void capacityAndUniqueness() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("sabado", "Acao comunitaria", 2);
        hub.enroll("sabado", "a");
        fails(IllegalStateException.class, () -> hub.enroll("sabado", "a"));
        hub.enroll("sabado", "b");
        fails(IllegalStateException.class, () -> hub.enroll("sabado", "c"));
        check(hub.getShift("sabado").available() == 0, "Turno nao deveria ter vagas");
        hub.cancel("sabado", "a");
        hub.enroll("sabado", "c");
        check(hub.getShift("sabado").enrolled() == 2, "Cancelar deve liberar vaga");
    }

    private static void invalidInputs() {
        VolunteerHub hub = new VolunteerHub();
        fails(IllegalArgumentException.class, () -> hub.addShift("sabado", "Acao", 0));
        fails(IllegalArgumentException.class, () -> hub.addShift("turno 1", "Acao", 2));
        hub.addShift("t1", "Acao", 1);
        fails(IllegalArgumentException.class, () -> hub.addShift("t1", "Acao", 1));
        fails(IllegalArgumentException.class, () -> hub.enroll("t1", "nome completo"));
        fails(IllegalArgumentException.class, () -> hub.cancel("inexistente", "a"));
        fails(IllegalStateException.class, () -> hub.cancel("t1", "a"));
        check(hub.getShift("t1").available() == 1, "Erro nao pode consumir vaga");
    }

    private static void concurrentEnrollment() throws InterruptedException {
        final VolunteerHub hub = new VolunteerHub();
        hub.addShift("dia", "Mutirao", 2);
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        final AtomicInteger accepted = new AtomicInteger();
        for (int i = 0; i < 30; i++) {
            final String person = "p" + i;
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    hub.enroll("dia", person);
                    accepted.incrementAndGet();
                } catch (IllegalStateException ignored) {
                    // Turno ficou cheio, comportamento esperado.
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads.add(thread);
            thread.start();
        }
        start.countDown();
        for (Thread thread : threads) thread.join();
        check(accepted.get() == 2, "Apenas duas inscricoes podem ser aceitas");
        check(hub.getShift("dia").available() == 0, "Vagas nao podem ficar negativas");
        check(hub.listShifts().size() == 1, "Snapshot incorreto");
    }

    private static void transferIsAtomicAndChecksCapacity() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("origem", "Acao de manha", 3);
        hub.addShift("destino", "Acao de tarde", 1);
        hub.enroll("origem", "ana");
        hub.enroll("origem", "bia");
        hub.enroll("destino", "caio");

        fails(IllegalStateException.class, () -> hub.transfer("origem", "destino", "ana"));
        check(hub.getShift("origem").enrolled() == 2, "Falha nao pode remover da origem");
        check(hub.getShift("destino").enrolled() == 1, "Falha nao pode alterar destino");

        hub.cancel("destino", "caio");
        VolunteerHub.ShiftView result = hub.transfer("origem", "destino", "ana");
        check(result.enrolled() == 1 && result.available() == 0, "Transferencia deve ocupar destino");
        check(hub.getShift("origem").enrolled() == 1, "Transferencia deve liberar origem");

        fails(IllegalArgumentException.class, () -> hub.transfer("origem", "origem", "bia"));
        fails(IllegalStateException.class, () -> hub.transfer("origem", "destino", "ausente"));
        check(hub.getShift("origem").enrolled() == 1, "Transferencia invalida nao altera vagas");

        hub.cancel("destino", "ana");
        hub.enroll("destino", "bia");
        fails(IllegalStateException.class, () -> hub.transfer("origem", "destino", "bia"));
        check(hub.getShift("origem").enrolled() == 1, "Duplicidade no destino preserva origem");
    }

    private static void concurrentTransfersRespectCapacity() throws InterruptedException {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("origem", "Acao A", 30);
        hub.addShift("destino", "Acao B", 1);

        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        AtomicInteger moved = new AtomicInteger();
        AtomicReference<Throwable> unexpected = new AtomicReference<>();
        for (int index = 0; index < 20; index++) {
            String volunteer = "p" + index;
            hub.enroll("origem", volunteer);
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    hub.transfer("origem", "destino", volunteer);
                    moved.incrementAndGet();
                } catch (IllegalStateException expectedFullTarget) {
                    // Only one of the twenty transfers can obtain the free slot.
                } catch (Throwable error) {
                    unexpected.compareAndSet(null, error);
                }
            });
            worker.start();
            threads.add(worker);
        }
        start.countDown();
        for (Thread worker : threads) worker.join();

        if (unexpected.get() != null) {
            throw new AssertionError("Erro inesperado em transferencia concorrente", unexpected.get());
        }
        check(moved.get() == 1, "Somente uma transferencia pode ocupar a ultima vaga");
        check(hub.getShift("destino").enrolled() == 1, "Destino nao pode exceder capacidade");
        check(hub.getShift("origem").enrolled() == 19, "Demais inscricoes devem permanecer na origem");
    }

    private static void firstAvailableAssignmentIsAtomic() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Turno inicial", 1);
        hub.addShift("tarde", "Turno alternativo", 2);
        hub.enroll("manha", "ocupado");

        VolunteerHub.ShiftView assigned =
            hub.enrollFirstAvailable(List.of("manha", "tarde"), "nova-pessoa");
        check(assigned.id().equals("tarde") && assigned.enrolled() == 1,
            "Deve respeitar a ordem e pular turnos lotados");

        fails(IllegalArgumentException.class,
            () -> hub.enrollFirstAvailable(List.of("manha", "inexistente"), "outro"));
        fails(IllegalArgumentException.class,
            () -> hub.enrollFirstAvailable(List.of("tarde", "tarde"), "outro"));
        fails(IllegalArgumentException.class,
            () -> hub.enrollFirstAvailable(List.of(), "outro"));
        fails(IllegalStateException.class,
            () -> hub.enrollFirstAvailable(List.of("manha", "tarde"), "nova-pessoa"));
        check(hub.getShift("tarde").enrolled() == 1,
            "Falha de validacao nao pode alterar inscricoes");

        hub.enrollFirstAvailable(List.of("manha", "tarde"), "segunda-pessoa");
        fails(IllegalStateException.class,
            () -> hub.enrollFirstAvailable(List.of("manha", "tarde"), "sem-vaga"));
        check(hub.getShift("tarde").available() == 0,
            "Nao pode ultrapassar capacidade");
    }

    private static void concurrentFirstAvailableAssignment() throws InterruptedException {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("um", "Acao A", 1);
        hub.addShift("dois", "Acao B", 2);
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        AtomicInteger accepted = new AtomicInteger();
        AtomicReference<Throwable> unexpected = new AtomicReference<>();
        for (int i = 0; i < 20; i++) {
            String id = "p" + i;
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    hub.enrollFirstAvailable(List.of("um", "dois"), id);
                    accepted.incrementAndGet();
                } catch (IllegalStateException noSlots) {
                    // Esperado apos as tres vagas serem ocupadas.
                } catch (Throwable error) {
                    unexpected.compareAndSet(null, error);
                }
            });
            worker.start();
            workers.add(worker);
        }
        start.countDown();
        for (Thread worker : workers) worker.join();
        if (unexpected.get() != null) {
            throw new AssertionError("Falha concorrente inesperada", unexpected.get());
        }
        check(accepted.get() == 3, "Devem ser aceitas exatamente tres inscricoes");
        check(hub.getShift("um").enrolled() == 1 && hub.getShift("dois").enrolled() == 2,
            "Cada turno deve preservar seu limite");
    }

    private static void volunteerShiftLookup() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Distribuicao de alimentos", 2);
        hub.addShift("tarde", "Triagem", 2);
        hub.addShift("noite", "Organizacao", 2);
        hub.enroll("manha", "vol-1");
        hub.enroll("tarde", "vol-1");

        List<VolunteerHub.ShiftView> snapshot = hub.shiftsForVolunteer("vol-1");
        check(snapshot.stream().map(VolunteerHub.ShiftView::id).toList()
                .equals(List.of("manha", "tarde")), "Deve listar turnos na ordem de cadastro");
        check(hub.shiftsForVolunteer("sem-inscricao").isEmpty(),
                "Voluntario sem inscricoes deve retornar lista vazia");
        fails(IllegalArgumentException.class, () -> hub.shiftsForVolunteer("nome invalido"));
        fails(UnsupportedOperationException.class, () -> snapshot.clear());

        hub.transfer("manha", "noite", "vol-1");
        check(snapshot.size() == 2 && snapshot.get(0).id().equals("manha"),
                "Snapshot antigo deve permanecer inalterado");
        check(hub.shiftsForVolunteer("vol-1").stream().map(VolunteerHub.ShiftView::id)
                .toList().equals(List.of("tarde", "noite")), "Transferencia deve atualizar consulta");
        hub.cancel("tarde", "vol-1");
        check(hub.shiftsForVolunteer("vol-1").stream().map(VolunteerHub.ShiftView::id)
                .toList().equals(List.of("noite")), "Cancelamento deve atualizar consulta");
    }

    private static void previewIsReadOnlyAndConfirmationRechecksCapacity() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Acao 1", 1);
        hub.addShift("tarde", "Acao 2", 2);
        List<String> candidates = List.of("manha", "tarde");

        VolunteerHub.ShiftView preview = hub.previewFirstAvailable(candidates, "pessoa-1");
        check(preview.id().equals("manha") && preview.available() == 1,
            "Previa deve indicar primeira vaga livre");
        check(hub.getShift("manha").available() == 1,
            "Previa nao deve reservar vaga");

        hub.enroll("manha", "pessoa-2");
        VolunteerHub.ShiftView confirmed = hub.enrollFirstAvailable(candidates, "pessoa-1");
        check(confirmed.id().equals("tarde") && confirmed.enrolled() == 1,
            "Confirmacao deve recalcular apos outra inscricao");
        check(preview.available() == 1,
            "Snapshot antigo deve continuar imutavel");

        VolunteerHub.ShiftView next = hub.previewFirstAvailable(candidates, "pessoa-3");
        check(next.id().equals("tarde") && next.available() == 1,
            "Previa deve considerar a capacidade atual");

        fails(IllegalArgumentException.class,
            () -> hub.previewFirstAvailable(List.of("manha", "inexistente"), "pessoa-4"));
        fails(IllegalArgumentException.class,
            () -> hub.previewFirstAvailable(List.of("tarde", "tarde"), "pessoa-4"));
        fails(IllegalArgumentException.class,
            () -> hub.previewFirstAvailable(candidates, "nome invalido"));
        fails(IllegalStateException.class,
            () -> hub.previewFirstAvailable(candidates, "pessoa-1"));
        check(hub.getShift("tarde").available() == 1,
            "Falhas na previa nao devem consumir vagas");

        hub.enroll("tarde", "pessoa-3");
        fails(IllegalStateException.class,
            () -> hub.previewFirstAvailable(candidates, "pessoa-4"));
        check(hub.getShift("manha").available() == 0
                && hub.getShift("tarde").available() == 0,
            "Previa de turnos lotados nao altera o estado");
    }

    private static void rejectsUnsafeActionNames() {
        VolunteerHub hub = new VolunteerHub();
        fails(IllegalArgumentException.class, () -> hub.addShift("turno", "Acao\nFalsa", 1));
        fails(IllegalArgumentException.class, () -> hub.addShift("turno", "Acao\u001b[31m", 1));
        fails(IllegalArgumentException.class, () -> hub.addShift("turno", "Acao\u202Eteste", 1));
        fails(IllegalArgumentException.class, () -> hub.addShift("turno", "Acao\u2066teste", 1));
        check(hub.listShifts().isEmpty(), "Descricoes invalidas nao podem criar turnos");
        check(hub.addShift("turno", "  Ação social  ", 1).action().equals("Ação social"),
            "Descricao com acentos e espaços deve ser normalizada");
    }

    private static void rejectsUnicodeLineAndDirectionControlsInAllActionPaths() {
        var hub = new VolunteerHub();
        var initial = hub.addShift("fixture", "Ação fictícia 👩‍💻", 3);
        hub.enroll("fixture", "fixture-participant");
        var before = hub.getShift("fixture");
        var summary = hub.capacityByAction();
        for (char unit : new char[] {0x061C, 0x200E, 0x200F, 0x2028, 0x2029}) {
            for (String name : List.of(unit + "Ação", "Ação" + unit + "fictícia", "Ação" + unit)) {
                fails(IllegalArgumentException.class, () -> hub.addShift("outro", name, 1));
                fails(IllegalArgumentException.class, () -> hub.renameAction("fixture", name));
                fails(IllegalArgumentException.class, () -> hub.capacityForAction(name));
                fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(name, 1));
                check(hub.listShifts().equals(List.of(before)), "Entrada insegura não altera o turno");
                check(hub.capacityByAction().equals(summary), "Entrada insegura não altera totais");
            }
        }
        check(hub.getShift("fixture").action().equals(initial.action()), "Emoji com joiner preservado");
        check(hub.capacityForAction(initial.action()).available() == 2, "Consulta válida preservada");
    }

    private static void respectsShiftCountLimit() {
        VolunteerHub hub = new VolunteerHub();
        for (int index = 0; index < 1000; index++) {
            hub.addShift("shift" + index, "Mutirao", 1);
        }
        fails(IllegalStateException.class, () -> hub.addShift("extra", "Mutirao", 1));
        check(hub.listShifts().size() == 1000, "Limite nao deve alterar turnos cadastrados");
    }

    private static void capacityAdjustmentPreservesEnrollments() {
        VolunteerHub hub = new VolunteerHub();
        VolunteerHub.ShiftView initial = hub.addShift("manha", "Mutirao", 2);
        hub.enroll("manha", "ana");
        hub.enroll("manha", "bia");

        fails(IllegalStateException.class, () -> hub.resizeShift("manha", 1));
        fails(IllegalArgumentException.class, () -> hub.resizeShift("manha", 0));
        fails(IllegalArgumentException.class, () -> hub.resizeShift("manha", 10001));
        fails(IllegalArgumentException.class, () -> hub.resizeShift("inexistente", 3));
        check(hub.getShift("manha").capacity() == 2, "Falhas devem conservar a capacidade");

        VolunteerHub.ShiftView expanded = hub.resizeShift("manha", 3);
        check(expanded.enrolled() == 2 && expanded.available() == 1, "Deve liberar nova vaga");
        hub.enroll("manha", "caio");
        hub.cancel("manha", "bia");
        VolunteerHub.ShiftView reduced = hub.resizeShift("manha", 2);
        check(reduced.enrolled() == 2 && reduced.available() == 0, "Pode reduzir ate a ocupacao");
        check(hub.shiftsForVolunteer("ana").equals(List.of(reduced)), "Inscricao deve ser preservada");
        check(initial.capacity() == 2 && initial.enrolled() == 0, "Snapshot antigo permanece intacto");
    }

    private static void availableShiftLookup() {
        VolunteerHub hub = new VolunteerHub();
        check(hub.listAvailableShifts(1).isEmpty(), "Catalogo vazio");
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(0));
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(10001));
        hub.addShift("manha", "Mutirao", 2);
        hub.addShift("tarde", "Doacoes", 3);
        hub.addShift("noite", "Triagem", 1);
        hub.enroll("noite", "voluntario-a");

        List<VolunteerHub.ShiftView> old = hub.listAvailableShifts(2);
        check(old.stream().map(VolunteerHub.ShiftView::id).toList().equals(List.of("manha", "tarde")),
            "A ordem de cadastro e o limiar inclusivo devem ser preservados");
        fails(UnsupportedOperationException.class, old::clear);
        check(hub.listAvailableShifts(1).size() == 2, "Turno cheio deve ficar fora");
        check(hub.listAvailableShifts(10000).isEmpty(), "Nenhum turno grande o suficiente");

        hub.enroll("manha", "voluntario-b");
        check(hub.listAvailableShifts(2).stream().map(VolunteerHub.ShiftView::id).toList()
            .equals(List.of("tarde")), "Consulta atual deve refletir inscricao");
        check(old.get(0).available() == 2, "Snapshot anterior permanece intacto");
        hub.cancel("noite", "voluntario-a");
        check(hub.listAvailableShifts(1).size() == 3, "Cancelamento deve tornar o turno visivel");
        check(hub.listShifts().size() == 3, "A consulta nao muda o catalogo");
    }

    private static void findsAvailableShiftsForOneAction() {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Mutirão", 2);
        hub.addShift("oficina", "Oficina", 5);
        hub.addShift("tarde", "Mutirão", 3);
        hub.addShift("noite", "Mutirão", 1);
        hub.enroll("tarde", "pessoa-1");

        var first = hub.listAvailableShifts("  Mutirão  ", 2);
        check(first.stream().map(VolunteerHub.ShiftView::id).toList().equals(List.of("manha", "tarde")),
            "Filtra pelo nome exato da ação e pelo limite inclusivo, na ordem de cadastro");
        fails(UnsupportedOperationException.class, first::clear);
        check(hub.listAvailableShifts("Outra", 1).isEmpty(), "Ação sem turnos retorna lista vazia");
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts("  ", 1));
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(null, 1));
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts("Mutirão", 0));
        fails(IllegalArgumentException.class, () -> hub.listAvailableShifts("Mutirão", 10001));

        hub.enroll("manha", "pessoa-2");
        check(hub.listAvailableShifts("Mutirão", 2).equals(List.of(hub.getShift("tarde"))),
            "Consulta seguinte reflete a ocupação atual");
        check(first.get(0).available() == 2, "Consulta anterior continua imutável");
        check(hub.listAvailableShifts(2).stream().map(VolunteerHub.ShiftView::id).toList()
            .equals(List.of("oficina", "tarde")), "Consulta geral continua com todas as ações");
    }

    private static void swapPreservesCapacityAndUpdatesBothEnrollments() {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Recepcao", 1);
        hub.addShift("tarde", "Triagem", 1);
        hub.enroll("manha", "p1");
        hub.enroll("tarde", "p2");

        var result = hub.swapEnrollments("manha", "p1", "tarde", "p2");
        check(result.stream().map(VolunteerHub.ShiftView::id).toList().equals(List.of("manha", "tarde")),
            "A ordem do resultado deve acompanhar a ordem da troca");
        check(result.stream().allMatch(v -> v.available() == 0 && v.capacity() == 1),
            "A troca deve preservar a capacidade mesmo com lotacao");
        check(hub.shiftsForVolunteer("p1").get(0).id().equals("tarde"), "p1 deveria mudar de turno");
        check(hub.shiftsForVolunteer("p2").get(0).id().equals("manha"), "p2 deveria mudar de turno");
        fails(UnsupportedOperationException.class, result::clear);
    }

    private static void invalidSwapKeepsTheOriginalEnrollments() {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Recepcao", 2);
        hub.addShift("tarde", "Triagem", 2);
        hub.enroll("manha", "p1");
        hub.enroll("tarde", "p2");
        fails(IllegalArgumentException.class, () -> hub.swapEnrollments("manha", "p1", "manha", "p2"));
        fails(IllegalArgumentException.class, () -> hub.swapEnrollments("manha", "p1", "tarde", "p1"));
        fails(IllegalStateException.class, () -> hub.swapEnrollments("manha", "p1", "tarde", "p3"));
        hub.enroll("tarde", "p1");
        fails(IllegalStateException.class, () -> hub.swapEnrollments("manha", "p1", "tarde", "p2"));
        check(hub.shiftsForVolunteer("p1").size() == 2, "Inscricoes de p1 deveriam permanecer");
        check(hub.shiftsForVolunteer("p2").get(0).id().equals("tarde"), "p2 nao deveria trocar");
        check(hub.getShift("manha").enrolled() == 1, "Erro nao pode alterar a origem");
    }

    private static void identicalConcurrentSwapsApplyExactlyOnce() throws InterruptedException {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Recepcao", 1);
        hub.addShift("tarde", "Triagem", 1);
        hub.enroll("manha", "p1");
        hub.enroll("tarde", "p2");
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        var rejected = new AtomicInteger();
        Runnable attempt = () -> {
            try {
                start.await();
                hub.swapEnrollments("manha", "p1", "tarde", "p2");
                accepted.incrementAndGet();
            } catch (IllegalStateException expected) {
                rejected.incrementAndGet();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        };
        var first = new Thread(attempt);
        var second = new Thread(attempt);
        first.start();
        second.start();
        start.countDown();
        first.join();
        second.join();
        check(accepted.get() == 1 && rejected.get() == 1, "Somente uma troca pode ser aplicada");
        check(hub.getShift("manha").available() == 0 && hub.getShift("tarde").available() == 0,
            "Capacidade constante sob concorrencia");
    }

    private static void summarizesCapacityByAction() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Mutirão", 3);
        hub.addShift("tarde", "Mutirão", 2);
        hub.addShift("noite", "Oficina", 5);
        hub.enroll("manha", "vol1");
        hub.enroll("tarde", "vol1");
        hub.enroll("noite", "vol2");
        var first = hub.capacityForAction("  Mutirão  ");
        check(first.equals(new VolunteerHub.ActionCapacity(2, 5, 2, 3)), "Inscrições por ação");
        hub.resizeShift("tarde", 4);
        hub.cancel("manha", "vol1");
        check(hub.capacityForAction("Mutirão").equals(new VolunteerHub.ActionCapacity(2, 7, 1, 6)),
            "Resumo atualizado");
        check(first.available() == 3, "Fotografia deve permanecer estável");
        check(hub.capacityForAction("Ausente").equals(new VolunteerHub.ActionCapacity(0, 0, 0, 0)),
            "Ação ausente começa com zeros");
        fails(IllegalArgumentException.class, () -> hub.capacityForAction(" "));
    }

    private static void enrollsWholeGroupOnlyWhenAllCanJoin() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("grupo", "Acao ficticia", 3);
        hub.enroll("grupo", "anterior");
        var before = hub.getShift("grupo");
        fails(IllegalStateException.class, () -> hub.enrollGroup("grupo", List.of("a", "b", "c")));
        fails(IllegalStateException.class, () -> hub.enrollGroup("grupo", List.of("a", "anterior")));
        fails(IllegalArgumentException.class, () -> hub.enrollGroup("grupo", List.of("a", "a")));
        fails(IllegalArgumentException.class, () -> hub.enrollGroup("grupo", List.of("a", "id invalido")));
        fails(IllegalArgumentException.class, () -> hub.enrollGroup("grupo", List.of()));
        check(before.equals(hub.getShift("grupo")), "Grupo recusado nao pode alterar turno");
        check(hub.shiftsForVolunteer("a").isEmpty(), "Grupo recusado nao pode escrever parte da lista");
        check(hub.shiftsForVolunteer("anterior").equals(List.of(before)), "Inscricao anterior deve ficar");
        var result = hub.enrollGroup("grupo", List.of("a", "b"));
        check(result.enrolled() == 3 && result.available() == 0, "Grupo preenche as vagas restantes");
        check(hub.shiftsForVolunteer("a").equals(List.of(result)), "Primeiro inscrito");
        check(hub.shiftsForVolunteer("b").equals(List.of(result)), "Segundo inscrito");
        check(before.enrolled() == 1, "Fotografia anterior nao muda");
    }

    private static void consumesBoundedInputOutsideTheHubLock() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("grupo", "Acao ficticia", 10000);
        AtomicInteger accessed = new AtomicInteger();
        Iterable<String> longInput = () -> java.util.stream.IntStream.range(0, 20000).mapToObj(i -> {
            check(!Thread.holdsLock(hub), "Iterable nao deve executar sob lock do hub");
            accessed.incrementAndGet();
            return "ficticio-" + i;
        }).iterator();

        fails(IllegalArgumentException.class, () -> hub.enrollGroup("grupo", longInput));
        check(accessed.get() <= 10001, "Validacao deve limitar consumo do Iterable");
        check(hub.getShift("grupo").enrolled() == 0, "Grupo grande nao pode inscrever parcialmente");
    }

    private static void copiesPriorityCandidatesOutsideTheHubLock() {
        var hub = new VolunteerHub();
        hub.addShift("manha", "Acao ficticia", 1);
        hub.addShift("tarde", "Acao ficticia", 2);
        var candidates = new java.util.AbstractList<String>() {
            @Override public int size() {
                check(!Thread.holdsLock(hub), "Tamanho da lista nao deve executar sob lock do hub");
                return 2;
            }
            @Override public String get(int index) {
                check(!Thread.holdsLock(hub), "Leitura dos candidatos nao deve executar sob lock do hub");
                return List.of("manha", "tarde").get(index);
            }
        };
        check(hub.previewFirstAvailable(candidates, "pessoa").id().equals("manha"), "Previa preserva ordem");
        check(hub.getShift("manha").available() == 1, "Previa nao pode reservar vagas");
        hub.enroll("manha", "outra");
        check(hub.enrollFirstAvailable(candidates, "pessoa").id().equals("tarde"), "Confirmacao reavalia vagas");
        fails(IllegalArgumentException.class, () -> hub.enrollFirstAvailable(
                java.util.Arrays.asList("tarde", null), "mais-uma"));
        check(hub.getShift("tarde").enrolled() == 1, "Lista invalida nao pode inscrever parcialmente");
    }

    private static void priorityCandidateIterationHasAnActualLimit() {
        var hub = new VolunteerHub();
        for (int i = 0; i <= 100; i++) hub.addShift("t" + i, "Acao ficticia", 1);
        AtomicInteger consumed = new AtomicInteger();
        var candidates = new java.util.AbstractList<String>() {
            // Simulate a caller whose size no longer agrees with its iteration.
            @Override public int size() { return 1; }
            @Override public String get(int index) { return "t" + index; }
            @Override public java.util.Iterator<String> iterator() {
                return java.util.stream.IntStream.range(0, 101).mapToObj(i -> {
                    consumed.incrementAndGet();
                    return "t" + i;
                }).iterator();
            }
        };
        fails(IllegalArgumentException.class, () -> hub.enrollFirstAvailable(candidates, "fixture"));
        check(consumed.get() == 101, "Candidatos devem ser limitados durante a iteracao");
        check(hub.shiftsForVolunteer("fixture").isEmpty(), "Lista grande nao pode consumir vagas");
    }

    private static void trimsPastedUnicodeSpacesInActionQueries() {
        VolunteerHub hub = new VolunteerHub();
        var morning = hub.addShift("manha", "\u00a0Mutirão fictício\u202f", 2);
        hub.addShift("tarde", "Mutirão fictício", 1);
        hub.addShift("outro", "Mutirão\u00a0fictício", 3);

        check(morning.action().equals("Mutirão fictício"), "Espaços externos não fazem parte do nome");
        check(hub.listAvailableShifts("\u202fMutirão fictício\u00a0", 2).equals(List.of(morning)),
            "Busca por ação deve ignorar espaços externos colados");
        check(hub.capacityForAction("\u2007Mutirão fictício\u202f")
                .equals(new VolunteerHub.ActionCapacity(2, 3, 0, 3)),
            "Resumo deve reunir os turnos da mesma ação");
        check(hub.capacityForAction("Mutirão\u00a0fictício")
                .equals(new VolunteerHub.ActionCapacity(1, 3, 0, 3)),
            "Espaços internos ainda distinguem nomes");
        fails(IllegalArgumentException.class, () -> hub.addShift("vazio", "\u00a0\u202f", 1));
        fails(IllegalArgumentException.class, () -> hub.capacityForAction("\u2007"));
    }

    private static void summarizesAllActionsInRegistrationOrder() {
        VolunteerHub hub = new VolunteerHub();
        check(hub.capacityByAction().isEmpty(), "Catálogo vazio não possui ações");
        hub.addShift("a1", "Ação fictícia B", 1);
        hub.addShift("b1", "Ação fictícia A", 3);
        hub.addShift("a2", "Ação fictícia B", 2);
        hub.enroll("a1", "voluntario-ficticio");
        hub.enroll("a2", "voluntario-ficticio");

        var summary = hub.capacityByAction();
        check(new ArrayList<>(summary.keySet()).equals(List.of("Ação fictícia B", "Ação fictícia A")),
            "Ordem deve seguir a primeira ocorrência de cada ação");
        check(summary.get("Ação fictícia B").equals(new VolunteerHub.ActionCapacity(2, 3, 2, 1)),
            "Soma deve incluir turnos lotados e contar inscrições, não pessoas");
        check(summary.get("Ação fictícia A").equals(hub.capacityForAction("Ação fictícia A")),
            "Consulta agregada deve corresponder à consulta individual");
        fails(UnsupportedOperationException.class, summary::clear);
        hub.cancel("a2", "voluntario-ficticio");
        check(summary.get("Ação fictícia B").enrolled() == 2, "Fotografia anterior não muda");
        check(hub.capacityByAction().get("Ação fictícia B").enrolled() == 1, "Nova consulta vê cancelamento");
    }

    private static void cancelsWholeGroupOnlyWhenAllAreEnrolled() {
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Acao ficticia", 3);
        hub.addShift("tarde", "Outra acao", 2);
        hub.enrollGroup("manha", List.of("p1", "p2", "p3"));
        hub.enroll("tarde", "p2");
        fails(IllegalStateException.class, () -> hub.cancelGroup("manha", List.of("p1", "ausente")));
        fails(IllegalArgumentException.class, () -> hub.cancelGroup("manha", List.of("p1", "p1")));
        fails(IllegalArgumentException.class, () -> hub.cancelGroup("manha", List.of()));
        fails(IllegalArgumentException.class, () -> hub.cancelGroup("manha", List.of("p1", "nome invalido")));
        check(hub.getShift("manha").enrolled() == 3, "Grupo invalido nao libera vaga parcialmente");
        var removed = hub.cancelGroup("manha", List.of("p1", "p2"));
        check(removed.enrolled() == 1 && removed.available() == 2, "Vagas liberadas de uma vez");
        check(hub.shiftsForVolunteer("p1").isEmpty(), "Primeira inscricao cancelada");
        check(hub.shiftsForVolunteer("p2").equals(List.of(hub.getShift("tarde"))),
            "Inscricao do outro turno nao muda");
        check(hub.shiftsForVolunteer("p3").equals(List.of(removed)), "Demais inscricoes preservadas");
    }

    private static void groupsCanonicallyEquivalentActionNames() {
        VolunteerHub hub = new VolunteerHub();
        String original = "Doac\u0327a\u0303o de livros";
        hub.addShift("manha", original, 1);
        hub.addShift("tarde", "Doação de livros", 2);
        hub.addShift("outro", "Doacao de livros", 4);
        hub.enroll("manha", "ficticio");
        var expected = new VolunteerHub.ActionCapacity(2, 3, 1, 2);
        check(hub.capacityForAction(" Doação de livros ").equals(expected),
            "Formas Unicode equivalentes pertencem a mesma acao");
        check(hub.capacityForAction(original).equals(expected), "Consulta decomposta tambem agrega");
        check(hub.listAvailableShifts(original, 1).equals(List.of(hub.getShift("tarde"))),
            "Consulta preserva disponibilidade e reconhece acao equivalente");
        check(new ArrayList<>(hub.capacityByAction().keySet()).equals(List.of(original, "Doacao de livros")),
            "Resumo conserva grafia original, ordem e distincao por acentos");
        check(hub.capacityByAction().get(original).equals(expected), "Resumo agrupa os totais");
        check(hub.getShift("manha").action().equals(original), "Turno preserva grafia individual");
    }

    private static void invalidUnicodeDoesNotCreateShift() {
        var hub = new VolunteerHub();
        for (char unit : new char[] {0xD800, 0xDFFF}) {
            String invalid = "Mutirão fictício " + unit;
            fails(IllegalArgumentException.class, () -> hub.addShift("manha", invalid, 5));
            check(hub.listShifts().isEmpty(), "Acao invalida alterou o cadastro");
        }
        String valid = "Mutirão fictício 😃 �";
        hub.addShift("manha", valid, 5);
        check(hub.getShift("manha").action().equals(valid), "Unicode valido preservado");
        check(hub.capacityForAction(valid).available() == 5, "Consulta preserva as vagas");
    }

    private static void transfersWholeGroupOnlyAfterValidatingEveryMember() {
        var hub = new VolunteerHub();
        hub.addShift("origem", "Triagem", 3);
        hub.addShift("destino", "Entrega", 1);
        hub.enrollGroup("origem", List.of("ana", "bia"));
        fails(IllegalStateException.class, () -> hub.transferGroup("origem", "destino", List.of("ana", "bia")));
        check(hub.getShift("origem").enrolled() == 2 && hub.getShift("destino").enrolled() == 0,
                "Capacidade insuficiente preserva ambos os turnos");
        hub.resizeShift("destino", 3);
        fails(IllegalStateException.class, () -> hub.transferGroup("origem", "destino", List.of("ana", "fora")));
        fails(IllegalArgumentException.class, () -> hub.transferGroup("origem", "destino", List.of("ana", "ana")));
        fails(IllegalArgumentException.class, () -> hub.transferGroup("origem", "origem", List.of("ana")));
        hub.enroll("destino", "bia");
        fails(IllegalStateException.class, () -> hub.transferGroup("origem", "destino", List.of("ana", "bia")));
        check(hub.getShift("origem").enrolled() == 2 && hub.getShift("destino").enrolled() == 1,
                "Conflito nao transfere nem a pessoa que poderia mudar");
        hub.cancel("destino", "bia");
        check(hub.transferGroup("origem", "destino", List.of("ana", "bia")).enrolled() == 2
                && hub.getShift("origem").enrolled() == 0, "Grupo inteiro transferido");
    }

    private static void renamesActionWithoutRecreatingShift() {
        var hub = new VolunteerHub();
        var before = hub.addShift("manha", "Entregas", 3);
        hub.addShift("tarde", "Doação", 2);
        hub.enroll("manha", "pessoa");
        fails(IllegalArgumentException.class, () -> hub.renameAction("manha", " "));
        check(hub.getShift("manha").action().equals("Entregas"), "Nome inválido não altera turno");
        var corrected = hub.renameAction("manha", "  Doac\u0327a\u0303o  ");
        check(corrected.id().equals(before.id()) && corrected.enrolled() == 1
                && corrected.available() == 2, "Correção preserva identidade, vagas e inscritos");
        check(hub.capacityForAction("Entregas").shifts() == 0, "Ação antiga deixa o resumo");
        check(hub.capacityForAction("Doação").equals(new VolunteerHub.ActionCapacity(2, 5, 1, 4)),
                "Ações equivalentes são agrupadas após a correção");
        check(hub.listShifts().get(0).equals(corrected)
                && hub.shiftsForVolunteer("pessoa").equals(List.of(corrected)),
                "Ordem e vínculo são preservados");
    }

    private static void summarizesWholeCatalogWithoutIdentifyingParticipants() {
        var hub = new VolunteerHub();
        check(hub.capacityOverview().equals(new VolunteerHub.CapacityOverview(0, 0, 0, 0, 0)),
                "Catalogo vazio tem totais zero");
        hub.addShift("primeiro", "Acao A", 1);
        hub.addShift("segundo", "Acao B", 3);
        hub.enroll("primeiro", "fixture-a");
        hub.enroll("segundo", "fixture-a");
        var before = hub.listShifts();
        var totals = hub.capacityOverview();
        check(totals.equals(new VolunteerHub.CapacityOverview(2, 1, 4, 2, 2)),
                "Conta inscricoes, turnos lotados e vagas em todas as acoes");
        check(hub.listShifts().equals(before), "Consulta nao altera turnos");
        hub.resizeShift("primeiro", 2);
        hub.cancel("segundo", "fixture-a");
        check(hub.capacityOverview().equals(new VolunteerHub.CapacityOverview(2, 0, 5, 1, 4)),
                "Nova consulta reflete capacidade e cancelamento");
        check(totals.equals(new VolunteerHub.CapacityOverview(2, 1, 4, 2, 2)),
                "Snapshot anterior imutavel");
        var maximum = new VolunteerHub();
        for (int i = 0; i < 1000; i++) maximum.addShift("turno-" + i, "Acao", 10000);
        check(maximum.capacityOverview().equals(
                new VolunteerHub.CapacityOverview(1000, 0, 10000000, 0, 10000000)),
                "Capacidade maxima do catalogo cabe na contagem inteira");
    }

    private static void diagnosticsDoNotEchoIdentifiers() {
        var hub = new VolunteerHub();
        String existing = "fixture-private-shift";
        String absent = "fixture-private-absent";
        String volunteer = "fixture-private-volunteer";
        hub.addShift(existing, "Acao ficticia", 2);
        hub.enroll(existing, volunteer);
        var before = hub.listShifts();
        List<Runnable> invalid = List.of(
                () -> hub.addShift(existing, "Acao ficticia", 2),
                () -> hub.enroll(absent, volunteer),
                () -> hub.previewFirstAvailable(List.of(existing, existing), volunteer),
                () -> hub.transfer(existing, absent, volunteer));
        for (Runnable command : invalid) {
            try {
                command.run();
                throw new AssertionError("Expected a validation error");
            } catch (IllegalArgumentException error) {
                check(!error.getMessage().contains("fixture-private"),
                    "Diagnostic must not echo identifiers");
            }
            check(hub.listShifts().equals(before), "Rejected command cannot change shifts");
        }
        check(hub.shiftsForVolunteer(volunteer).equals(before), "Enrollment preserved");
    }

    private static void rejectsInvisibleOnlyActionNames() {
        var hub = new VolunteerHub();
        hub.addShift("fixture", "Acao ficticia", 3);
        hub.enroll("fixture", "voluntario-ficticio");
        var before = hub.listShifts();
        // Format-only strings do not provide a visible action label.
        for (String name : List.of("\u200B", "\u200D", "\uFEFF", " \u200C\u00AD\u00A0",
                "\uFE0F", "\uDB40\uDD00", "\u034F")) {
            fails(IllegalArgumentException.class, () -> hub.addShift("new", name, 1));
            fails(IllegalArgumentException.class, () -> hub.renameAction("fixture", name));
            fails(IllegalArgumentException.class, () -> hub.capacityForAction(name));
            fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(name, 1));
            check(hub.listShifts().equals(before), "Nome sem rotulo preserva turnos e inscritos");
        }
        for (String name : List.of("Acao \u200D visivel", "مبادرة \u200C محلية", "Equipe 👩‍💻",
                "Mutira\u0303o", "Acao ✈️")) {
            var renamed = hub.renameAction("fixture", name);
            check(renamed.action().equals(name) && renamed.enrolled() == 1,
                    "Rotulo com caracteres visiveis e uniao Unicode permanece valido");
            check(hub.capacityForAction(name).enrolled() == 1, "Consulta preserva acao valida");
        }
    }

    private static void combiningMarksNeedActionLabelContent() {
        var hub = new VolunteerHub();
        hub.addShift("fixture", "Mutirao", 3);
        hub.enroll("fixture", "voluntario-ficticio");
        var before = hub.listShifts();
        // Detached combining marks, spacing marks and enclosing marks are not
        // meaningful action labels on their own.
        for (String name : List.of("\u0301", "\u20DD", "\u0903",
                "\u0301\u200D\u20DD", "\uD834\uDD65")) {
            fails(IllegalArgumentException.class, () -> hub.addShift("new", name, 1));
            fails(IllegalArgumentException.class, () -> hub.renameAction("fixture", name));
            fails(IllegalArgumentException.class, () -> hub.capacityForAction(name));
            fails(IllegalArgumentException.class, () -> hub.listAvailableShifts(name, 1));
            check(hub.listShifts().equals(before), "Nome sem base preserva cadastro e inscricoes");
        }
        for (String name : List.of("A\u0301", "क\u0903", "A\u20DD", "Equipe 👩‍💻")) {
            check(hub.renameAction("fixture", name).action().equals(name), "Marca acompanhada de base preservada");
            check(hub.capacityForAction(name).enrolled() == 1, "Consulta preserva inscricao");
        }
    }

    private static void groupPriorityPreviewAndEnrollmentAreAtomic() {
        var hub = new VolunteerHub();
        hub.addShift("small", "Acao A", 1);
        hub.addShift("first", "Acao B", 2);
        hub.addShift("next", "Acao C", 3);
        var candidates = List.of("small", "first", "next");
        var group = List.of("fixture-one", "fixture-two");
        var before = hub.listShifts();
        var preview = hub.previewGroupFirstAvailable(candidates, group);
        check(preview.id().equals("first") && preview.enrolled() == 0, "Deve prever a primeira vaga para todo o grupo");
        check(hub.listShifts().equals(before), "Previa nao reserva vagas");
        hub.enroll("first", "ocupado");
        var selected = hub.enrollGroupFirstAvailable(candidates, group);
        check(selected.id().equals("next") && selected.enrolled() == 2, "Confirmacao deve recalcular");
        check(hub.getShift("first").enrolled() == 1, "Nenhuma inscricao parcial");
        check(hub.shiftsForVolunteer("fixture-one").equals(List.of(selected)), "Primeira pessoa inscrita");
        check(hub.shiftsForVolunteer("fixture-two").equals(List.of(selected)), "Segunda pessoa inscrita");

        before = hub.listShifts();
        fails(IllegalStateException.class, () -> hub.enrollGroupFirstAvailable(candidates, List.of("fixture-one", "other")));
        fails(IllegalStateException.class, () -> hub.enrollGroupFirstAvailable(candidates, List.of("a", "b")));
        fails(IllegalArgumentException.class, () -> hub.previewGroupFirstAvailable(List.of("small", "unknown"), group));
        fails(IllegalArgumentException.class, () -> hub.enrollGroupFirstAvailable(candidates, List.of("a", "a")));
        fails(IllegalArgumentException.class, () -> hub.enrollGroupFirstAvailable(candidates, List.of()));
        check(hub.listShifts().equals(before), "Falhas devem preservar todos os turnos");
    }

    private static void concurrentGroupPriorityEnrollment() throws InterruptedException {
        var hub = new VolunteerHub();
        hub.addShift("first", "Acao A", 3);
        var start = new CountDownLatch(1);
        var successes = new AtomicInteger();
        var unexpected = new AtomicReference<Throwable>();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int id = i;
            var worker = new Thread(() -> {
                try {
                    start.await();
                    hub.enrollGroupFirstAvailable(List.of("first"), List.of("a" + id, "b" + id));
                    successes.incrementAndGet();
                } catch (IllegalStateException expectedFull) {
                    // The next two-person group cannot fit the remaining place.
                } catch (Throwable error) {
                    unexpected.compareAndSet(null, error);
                }
            });
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        for (Thread worker : workers) worker.join();
        if (unexpected.get() != null) throw new AssertionError(unexpected.get());
        check(successes.get() == 1 && hub.getShift("first").enrolled() == 2,
            "Apenas um grupo inteiro pode ser aceito");
    }

    private static void atomicCapacityChanges() {
        var hub = new VolunteerHub();
        hub.addShift("a", "Acao", 4);
        hub.addShift("b", "Acao", 3);
        hub.enroll("b", "fixture-1");
        hub.enroll("b", "fixture-2");
        var before = hub.listShifts();
        var first = new VolunteerHub.CapacityChange("a", 7);
        fails(IllegalStateException.class, () -> hub.resizeShifts(List.of(first,
            new VolunteerHub.CapacityChange("b", 1))));
        fails(IllegalArgumentException.class, () -> hub.resizeShifts(List.of(first,
            new VolunteerHub.CapacityChange("missing", 3))));
        fails(IllegalArgumentException.class, () -> hub.resizeShifts(List.of(first, first)));
        fails(IllegalArgumentException.class, () -> hub.resizeShifts(List.of(first,
            new VolunteerHub.CapacityChange("b", 0))));
        fails(IllegalArgumentException.class, () -> hub.resizeShifts(List.of()));
        fails(IllegalArgumentException.class, () -> hub.resizeShifts(null));
        check(hub.listShifts().equals(before), "Falha em lote preserva todas as capacidades");
        var result = hub.resizeShifts(List.of(new VolunteerHub.CapacityChange("b", 2), first));
        check(result.equals(List.of(hub.getShift("b"), hub.getShift("a"))), "Ordem do lote");
        check(result.get(0).capacity() == 2 && result.get(0).enrolled() == 2
            && result.get(1).capacity() == 7, "Capacidades alteradas, inscricoes preservadas");
        try {
            result.clear();
            throw new AssertionError("Resultado deve ser imutavel");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void concurrentCapacityBatchesRemainWhole() throws InterruptedException {
        var hub = new VolunteerHub();
        hub.addShift("a", "Acao", 2);
        hub.addShift("b", "Acao", 2);
        var start = new CountDownLatch(1);
        var unexpected = new AtomicReference<Throwable>();
        var readers = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) {
            final int capacity = i + 2;
            readers.add(new Thread(() -> {
                try {
                    start.await();
                    for (int n = 0; n < 100; n++) {
                        hub.resizeShifts(List.of(new VolunteerHub.CapacityChange("a", capacity),
                            new VolunteerHub.CapacityChange("b", capacity)));
                        var snapshot = hub.listShifts();
                        check(snapshot.get(0).capacity() == snapshot.get(1).capacity(),
                            "Leitura nao pode observar metade do lote");
                    }
                } catch (Throwable failure) {
                    unexpected.compareAndSet(null, failure);
                }
            }));
        }
        readers.forEach(Thread::start);
        start.countDown();
        for (var reader : readers) reader.join();
        if (unexpected.get() != null) throw new AssertionError(unexpected.get());
    }

    private static void summarizesGroupAvailabilityWithoutReservation() {
        var hub = new VolunteerHub();
        check(hub.groupAvailability(3).equals(new VolunteerHub.GroupAvailability(3, 0, 0, 0, 0, 0)),
            "Catalogo vazio deve retornar zeros");
        hub.addShift("a", "Acao", 6);
        hub.addShift("b", "Acao", 4);
        hub.addShift("c", "Acao", 2);
        hub.addShift("d", "Acao", 1);
        hub.enroll("b", "ficticio-1");
        hub.enroll("d", "ficticio-2");
        var before = hub.listShifts();
        var overview = hub.groupAvailability(3);
        check(overview.equals(new VolunteerHub.GroupAvailability(3, 4, 2, 2, 3, 2)),
            "Grupos teoricos e vagas residuais devem respeitar cada turno");
        check(hub.listShifts().equals(before), "Consulta nao reserva vagas");
        check(hub.groupAvailability(1).equals(new VolunteerHub.GroupAvailability(1, 4, 3, 1, 11, 0)),
            "Grupo unitario equivale a vagas livres");
        check(hub.groupAvailability(10000).equals(new VolunteerHub.GroupAvailability(10000, 4, 0, 4, 0, 11)),
            "Limite superior permitido e vagas residuais");
        fails(IllegalArgumentException.class, () -> hub.groupAvailability(0));
        fails(IllegalArgumentException.class, () -> hub.groupAvailability(10001));
        hub.enroll("a", "ficticio-3");
        check(overview.possibleGroups() == 3, "Snapshot nao muda apos inscricao");
        check(hub.groupAvailability(3).possibleGroups() == 2, "Novo snapshot deve recalcular");
    }

    public static void main(String[] args) throws InterruptedException {
        summarizesGroupAvailabilityWithoutReservation();
        atomicCapacityChanges();
        concurrentCapacityBatchesRemainWhole();
        groupPriorityPreviewAndEnrollmentAreAtomic();
        concurrentGroupPriorityEnrollment();
        rejectsInvisibleOnlyActionNames();
        combiningMarksNeedActionLabelContent();
        diagnosticsDoNotEchoIdentifiers();
        summarizesWholeCatalogWithoutIdentifyingParticipants();
        renamesActionWithoutRecreatingShift();
        swapPreservesCapacityAndUpdatesBothEnrollments();
        invalidSwapKeepsTheOriginalEnrollments();
        identicalConcurrentSwapsApplyExactlyOnce();
        availableShiftLookup();
        findsAvailableShiftsForOneAction();
        capacityAndUniqueness();
        enrollsWholeGroupOnlyWhenAllCanJoin();
        cancelsWholeGroupOnlyWhenAllAreEnrolled();
        consumesBoundedInputOutsideTheHubLock();
        copiesPriorityCandidatesOutsideTheHubLock();
        priorityCandidateIterationHasAnActualLimit();
        summarizesCapacityByAction();
        summarizesAllActionsInRegistrationOrder();
        trimsPastedUnicodeSpacesInActionQueries();
        groupsCanonicallyEquivalentActionNames();
        capacityAdjustmentPreservesEnrollments();
        invalidInputs();
        rejectsUnsafeActionNames();
        rejectsUnicodeLineAndDirectionControlsInAllActionPaths();
        invalidUnicodeDoesNotCreateShift();
        respectsShiftCountLimit();
        concurrentEnrollment();
        transferIsAtomicAndChecksCapacity();
        transfersWholeGroupOnlyAfterValidatingEveryMember();
        concurrentTransfersRespectCapacity();
        firstAvailableAssignmentIsAtomic();
        concurrentFirstAvailableAssignment();
        volunteerShiftLookup();
        previewIsReadOnlyAndConfirmationRechecksCapacity();
        System.out.println("PASS: capacity, uniqueness, cancellation, transfers, concurrency");
    }
}
