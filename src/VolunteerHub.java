import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Primeiro dominio local para organizar vagas de acoes comunitarias.
 *
 * Sem dados pessoais reais, autenticacao ou persistencia nesta versao.
 * Todas as operacoes de vagas sao sincronizadas na instancia, impedindo
 * excesso de inscricoes por chamadas concorrentes no mesmo processo.
 */
public final class VolunteerHub {
    private static final int MAX_CAPACITY = 10000;
    private static final ActionCapacity EMPTY_CAPACITY = new ActionCapacity(0, 0, 0, 0);

    public record CapacityChange(String shiftId, int capacity) {}
    public record ShiftView(String id, String action, int capacity, int enrolled, int available) {}
    public record ActionCapacity(int shifts, int capacity, int enrolled, int available) {}
    public record CapacityOverview(int shifts, int fullShifts, int capacity, int enrolled, int available) {}

    public record GroupAvailability(int groupSize, int shifts, int fittingShifts,
        int nonFittingShifts, int possibleGroups, int residualPlaces) {}

    private static final class Shift {
        final String id;
        String action;
        String actionKey;
        int capacity;
        final Set<String> enrolled = new LinkedHashSet<>();

        Shift(String id, String action, int capacity) {
            this.id = id;
            this.action = action;
            this.actionKey = actionKey(action);
            this.capacity = capacity;
        }

        ShiftView snapshot() {
            return new ShiftView(id, action, capacity, enrolled.size(), capacity - enrolled.size());
        }
    }

    private final Map<String, Shift> shifts = new LinkedHashMap<>();

    private static String token(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 80 || !value.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(field + " deve ter 1 a 80 letras, digitos ou _ -");
        }
        return value;
    }

    private static String description(String value) {
        if (value == null || value.length() > 140 ||
            value.codePoints().anyMatch(cp -> Character.isISOControl(cp) ||
                (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) ||
                cp == 0x061C || cp == 0x200E || cp == 0x200F ||
                cp == 0x2028 || cp == 0x2029 ||
                (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069))) {
            throw new IllegalArgumentException("Nome da acao invalido");
        }
        int first = 0;
        int last = value.length();
        while (first < last && isActionEdgeSpace(value.charAt(first))) first++;
        while (last > first && isActionEdgeSpace(value.charAt(last - 1))) last--;
        if (first == last) throw new IllegalArgumentException("Nome da acao invalido");
        String name = value.substring(first, last);
        if (name.codePoints().allMatch(VolunteerHub::isNonLabelCodePoint)) {
            throw new IllegalArgumentException("Nome da acao invalido");
        }
        return name;
    }

    // Format characters can be part of legitimate writing (e.g. ZWNJ)
    // or emoji (ZWJ), and combining marks can accompany a base character.
    // Refuse only names with no other label content.
    private static boolean isNonLabelCodePoint(int cp) {
        int type = Character.getType(cp);
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp) ||
                type == Character.FORMAT || type == Character.NON_SPACING_MARK ||
                type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    private static String actionKey(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC);
    }

    private static boolean isActionEdgeSpace(char ch) {
        return Character.isWhitespace(ch) || Character.isSpaceChar(ch);
    }

    private static void validateCapacity(int capacity) {
        if (capacity < 1 || capacity > MAX_CAPACITY) {
            throw new IllegalArgumentException("Capacidade deve ser de 1 a 10000");
        }
    }

    public synchronized ShiftView addShift(String id, String action, int capacity) {
        id = token(id, "turno");
        validateCapacity(capacity);
        if (shifts.containsKey(id)) {
            throw new IllegalArgumentException("Turno duplicado");
        }
        if (shifts.size() >= 1000) {
            throw new IllegalStateException("Limite de 1000 turnos atingido");
        }
        Shift shift = new Shift(id, description(action), capacity);
        shifts.put(id, shift);
        return shift.snapshot();
    }

    private Shift requireShift(String id) {
        Shift shift = shifts.get(token(id, "turno"));
        if (shift == null) throw new IllegalArgumentException("Turno nao encontrado");
        return shift;
    }

    /** Adjusts capacity atomically without cancelling existing enrollments. */
    public synchronized ShiftView resizeShift(String shiftId, int capacity) {
        Shift shift = requireShift(shiftId);
        validateCapacity(capacity);
        if (capacity < shift.enrolled.size()) {
            throw new IllegalStateException("Capacidade menor que o total de inscritos");
        }
        shift.capacity = capacity;
        return shift.snapshot();
    }

    /** Adjusts every listed capacity atomically, preserving existing enrollments. */
    public List<ShiftView> resizeShifts(List<CapacityChange> changes) {
        if (changes == null) throw new IllegalArgumentException("Alteracoes obrigatorias");
        // Validate and copy caller-owned iteration before locking the hub.
        Map<String, Integer> requested = new LinkedHashMap<>();
        for (CapacityChange change : changes) {
            if (change == null || requested.size() >= 1000) {
                throw new IllegalArgumentException("Informe de 1 a 1000 alteracoes");
            }
            String id = token(change.shiftId(), "turno");
            validateCapacity(change.capacity());
            if (requested.putIfAbsent(id, change.capacity()) != null) {
                throw new IllegalArgumentException("Turno repetido no lote");
            }
        }
        if (requested.isEmpty()) throw new IllegalArgumentException("Alteracoes obrigatorias");
        synchronized (this) {
            List<Shift> targets = new ArrayList<>(requested.size());
            for (var entry : requested.entrySet()) {
                Shift shift = requireShift(entry.getKey());
                if (entry.getValue() < shift.enrolled.size()) {
                    throw new IllegalStateException("Capacidade menor que o total de inscritos");
                }
                targets.add(shift);
            }
            List<ShiftView> result = new ArrayList<>(targets.size());
            for (Shift shift : targets) {
                shift.capacity = requested.get(shift.id);
                result.add(shift.snapshot());
            }
            return List.copyOf(result);
        }
    }

    /** Corrects the action while keeping the shift's identity and enrollments. */
    public synchronized ShiftView renameAction(String shiftId, String action) {
        Shift shift = requireShift(shiftId);
        String name = description(action);
        shift.action = name;
        shift.actionKey = actionKey(name);
        return shift.snapshot();
    }

    public synchronized ShiftView enroll(String shiftId, String volunteerId) {
        Shift shift = requireShift(shiftId);
        volunteerId = token(volunteerId, "voluntario");
        if (shift.enrolled.contains(volunteerId)) {
            throw new IllegalStateException("Voluntario ja inscrito no turno");
        }
        if (shift.enrolled.size() == shift.capacity) {
            throw new IllegalStateException("Turno sem vagas");
        }
        shift.enrolled.add(volunteerId);
        return shift.snapshot();
    }

    /** Enrolls every member of a group in one shift, or enrolls none. */
    public ShiftView enrollGroup(String shiftId, Iterable<String> volunteerIds) {
        token(shiftId, "turno");
        Set<String> group = validatedGroup(volunteerIds);

        synchronized (this) {
            Shift shift = requireShift(shiftId);
            for (String id : group) {
                if (shift.enrolled.contains(id)) {
                    throw new IllegalStateException("Voluntario ja inscrito no turno");
                }
            }
            if (group.size() > shift.capacity - shift.enrolled.size()) {
                throw new IllegalStateException("Turno sem vagas para o grupo");
            }
            shift.enrolled.addAll(group);
            return shift.snapshot();
        }
    }

    private static Set<String> validatedGroup(Iterable<String> volunteerIds) {
        if (volunteerIds == null) throw new IllegalArgumentException("Grupo obrigatorio");

        // Copy/validate caller-supplied iteration outside the hub lock.
        Set<String> group = new LinkedHashSet<>();
        for (String id : volunteerIds) {
            if (group.size() == MAX_CAPACITY) {
                throw new IllegalArgumentException("Grupo deve ter de 1 a 10000 voluntarios");
            }
            if (!group.add(token(id, "voluntario"))) {
                throw new IllegalArgumentException("Voluntario duplicado no grupo");
            }
        }
        if (group.isEmpty()) throw new IllegalArgumentException("Grupo obrigatorio");

        return group;
    }

    /** Cancels every listed active enrollment in this shift, or cancels none. */
    public ShiftView cancelGroup(String shiftId, Iterable<String> volunteerIds) {
        token(shiftId, "turno");
        Set<String> group = validatedGroup(volunteerIds);
        synchronized (this) {
            Shift shift = requireShift(shiftId);
            if (!shift.enrolled.containsAll(group)) {
                throw new IllegalStateException("Inscricao ativa nao encontrada");
            }
            shift.enrolled.removeAll(group);
            return shift.snapshot();
        }
    }

    public synchronized ShiftView cancel(String shiftId, String volunteerId) {
        Shift shift = requireShift(shiftId);
        volunteerId = token(volunteerId, "voluntario");
        if (!shift.enrolled.remove(volunteerId)) {
            throw new IllegalStateException("Inscricao ativa nao encontrada");
        }
        return shift.snapshot();
    }

    /**
     * Transfer an active enrollment atomically between shifts. All validation
     * happens before either set changes, so a full target leaves the source
     * enrollment untouched.
     */
    public synchronized ShiftView transfer(
            String sourceId, String destinationId, String volunteerId) {
        Shift source = requireShift(sourceId);
        Shift destination = requireShift(destinationId);
        volunteerId = token(volunteerId, "voluntario");

        if (source == destination) {
            throw new IllegalArgumentException("Turnos de origem e destino devem ser diferentes");
        }
        if (!source.enrolled.contains(volunteerId)) {
            throw new IllegalStateException("Voluntario nao inscrito na origem");
        }
        if (destination.enrolled.contains(volunteerId)) {
            throw new IllegalStateException("Voluntario ja inscrito no destino");
        }
        if (destination.enrolled.size() >= destination.capacity) {
            throw new IllegalStateException("Turno de destino sem vagas");
        }

        source.enrolled.remove(volunteerId);
        destination.enrolled.add(volunteerId);
        return destination.snapshot();
    }

    /** Transfers all active group enrollments, or leaves both shifts unchanged. */
    public ShiftView transferGroup(String sourceId, String destinationId, Iterable<String> volunteerIds) {
        token(sourceId, "origem");
        token(destinationId, "destino");
        Set<String> group = validatedGroup(volunteerIds);
        synchronized (this) {
            Shift source = requireShift(sourceId);
            Shift destination = requireShift(destinationId);
            if (source == destination) {
                throw new IllegalArgumentException("Turnos de origem e destino devem ser diferentes");
            }
            if (!source.enrolled.containsAll(group)) {
                throw new IllegalStateException("Voluntario nao inscrito na origem");
            }
            for (String id : group) {
                if (destination.enrolled.contains(id)) {
                    throw new IllegalStateException("Voluntario ja inscrito no destino");
                }
            }
            if (group.size() > destination.capacity - destination.enrolled.size()) {
                throw new IllegalStateException("Turno de destino sem vagas para o grupo");
            }
            source.enrolled.removeAll(group);
            destination.enrolled.addAll(group);
            return destination.snapshot();
        }
    }

    /**
     * Exchange two active enrollments in one operation, even if both shifts
     * are full. Returns immutable snapshots in input shift order.
     */
    public synchronized List<ShiftView> swapEnrollments(
            String firstShiftId, String firstVolunteerId,
            String secondShiftId, String secondVolunteerId) {
        Shift first = requireShift(firstShiftId);
        Shift second = requireShift(secondShiftId);
        String firstVolunteer = token(firstVolunteerId, "primeiro voluntario");
        String secondVolunteer = token(secondVolunteerId, "segundo voluntario");
        if (first == second || firstVolunteer.equals(secondVolunteer)) {
            throw new IllegalArgumentException("Informe turnos e voluntarios distintos");
        }
        if (!first.enrolled.contains(firstVolunteer) || !second.enrolled.contains(secondVolunteer)) {
            throw new IllegalStateException("As duas inscricoes de origem precisam estar ativas");
        }
        if (first.enrolled.contains(secondVolunteer) || second.enrolled.contains(firstVolunteer)) {
            throw new IllegalStateException("Um dos voluntarios ja esta inscrito no turno de destino");
        }
        first.enrolled.remove(firstVolunteer);
        second.enrolled.remove(secondVolunteer);
        first.enrolled.add(secondVolunteer);
        second.enrolled.add(firstVolunteer);
        return List.of(first.snapshot(), second.snapshot());
    }

    /**
     * Assign a volunteer to the first available shift in caller priority order.
     * Check every candidate and existing enrollment before changing any shift,
     * so invalid input and full shifts cannot cause partial enrollment.
     */
    public ShiftView previewFirstAvailable(List<String> candidateShiftIds, String volunteerId) {
        String volunteer = token(volunteerId, "voluntario");
        List<String> ids = validatedCandidates(candidateShiftIds);
        synchronized (this) {
            return selectFirstAvailable(ids, Set.of(volunteer)).snapshot();
        }
    }

    public ShiftView enrollFirstAvailable(List<String> candidateShiftIds, String volunteerId) {
        String volunteer = token(volunteerId, "voluntario");
        List<String> ids = validatedCandidates(candidateShiftIds);
        synchronized (this) {
            Shift selected = selectFirstAvailable(ids, Set.of(volunteer));
            selected.enrolled.add(volunteer);
            return selected.snapshot();
        }
    }

    /** Previews the first candidate that can accommodate the entire group, without reserving. */
    public ShiftView previewGroupFirstAvailable(List<String> candidateShiftIds, Iterable<String> volunteerIds) {
        List<String> ids = validatedCandidates(candidateShiftIds);
        Set<String> group = validatedGroup(volunteerIds);
        synchronized (this) {
            return selectFirstAvailable(ids, group).snapshot();
        }
    }

    /** Enrolls the entire group in the first eligible shift or changes nothing. */
    public ShiftView enrollGroupFirstAvailable(List<String> candidateShiftIds, Iterable<String> volunteerIds) {
        List<String> ids = validatedCandidates(candidateShiftIds);
        Set<String> group = validatedGroup(volunteerIds);
        synchronized (this) {
            Shift selected = selectFirstAvailable(ids, group);
            selected.enrolled.addAll(group);
            return selected.snapshot();
        }
    }

    private static List<String> validatedCandidates(List<String> candidateShiftIds) {
        if (candidateShiftIds == null || candidateShiftIds.isEmpty() || candidateShiftIds.size() > 100) {
            throw new IllegalArgumentException("Informe de 1 a 100 turnos candidatos");
        }
        // Caller-owned lists may run custom code while being iterated. Copy
        // before locking the hub; bound actual consumption as well as size().
        Set<String> uniqueIds = new LinkedHashSet<>();
        for (String id : candidateShiftIds) {
            if (uniqueIds.size() == 100) {
                throw new IllegalArgumentException("Informe de 1 a 100 turnos candidatos");
            }
            if (!uniqueIds.add(token(id, "turno"))) {
                throw new IllegalArgumentException("Turno candidato repetido");
            }
        }
        if (uniqueIds.isEmpty()) {
            throw new IllegalArgumentException("Informe de 1 a 100 turnos candidatos");
        }
        return List.copyOf(uniqueIds);
    }

    /**
     * Resolves the eligible shift using a private copy of candidate IDs and
     * the current hub state, under the same lock as enrollment.
     */
    private Shift selectFirstAvailable(List<String> candidateShiftIds, Set<String> volunteers) {
        List<Shift> candidates = new ArrayList<>(candidateShiftIds.size());
        for (String id : candidateShiftIds) {
            candidates.add(requireShift(id));
        }

        for (Shift shift : candidates) {
            if (!Collections.disjoint(shift.enrolled, volunteers)) {
                throw new IllegalStateException("Voluntario ja inscrito em turno candidato");
            }
        }

        for (Shift shift : candidates) {
            if (volunteers.size() <= shift.capacity - shift.enrolled.size()) {
                return shift;
            }
        }
        throw new IllegalStateException("Nenhum turno candidato com vagas livres");
    }

    /**
     * Returns an immutable snapshot of shifts containing the volunteer.
     * Shift order follows registration order; no personal details are exposed.
     */
    public synchronized List<ShiftView> shiftsForVolunteer(String volunteerId) {
        volunteerId = token(volunteerId, "voluntario");
        List<ShiftView> result = new ArrayList<>();
        for (Shift shift : shifts.values()) {
            if (shift.enrolled.contains(volunteerId)) {
                result.add(shift.snapshot());
            }
        }
        return List.copyOf(result);
    }

    /** Reads an existing shift without requiring a vacant place or changing enrollment. */
    public synchronized Optional<ShiftView> findShift(String shiftId) {
        Shift shift = shifts.get(token(shiftId, "turno"));
        return shift == null ? Optional.empty() : Optional.of(shift.snapshot());
    }

    public synchronized ShiftView getShift(String shiftId) {
        return requireShift(shiftId).snapshot();
    }

    public synchronized List<ShiftView> listShifts() {
        List<ShiftView> result = new ArrayList<>();
        for (Shift shift : shifts.values()) result.add(shift.snapshot());
        return List.copyOf(result);
    }

    /**
     * Returns shifts with at least the requested number of free places, in
     * registration order. The immutable snapshot does not reserve any place.
     */
    public synchronized List<ShiftView> listAvailableShifts(int minimumPlaces) {
        return availableShifts(null, minimumPlaces);
    }

    /**
     * Same availability snapshot, limited to the exact action name (after
     * trimming and Unicode canonical normalization), just like capacityForAction.
     */
    public synchronized List<ShiftView> listAvailableShifts(String action, int minimumPlaces) {
        return availableShifts(actionKey(description(action)), minimumPlaces);
    }

    private List<ShiftView> availableShifts(String action, int minimumPlaces) {
        if (minimumPlaces < 1 || minimumPlaces > 10000) {
            throw new IllegalArgumentException("Minimo de vagas deve ser de 1 a 10000");
        }
        List<ShiftView> result = new ArrayList<>();
        for (Shift shift : shifts.values()) {
            if (action != null && !shift.actionKey.equals(action)) continue;
            ShiftView view = shift.snapshot();
            if (view.available() >= minimumPlaces) {
                result.add(view);
            }
        }
        return List.copyOf(result);
    }

    /** Count the whole catalog in one snapshot, without names or identifiers. */
    public synchronized CapacityOverview capacityOverview() {
        int capacity = 0, enrolled = 0, full = 0;
        for (Shift shift : shifts.values()) {
            int count = shift.enrolled.size();
            capacity += shift.capacity;
            enrolled += count;
            if (count == shift.capacity) full++;
        }
        return new CapacityOverview(shifts.size(), full, capacity, enrolled, capacity - enrolled);
    }

    /**
     * Counts theoretical whole-group slots, respecting the boundary of each
     * shift. Does not assign volunteers or reserve places.
     */
    public synchronized GroupAvailability groupAvailability(int groupSize) {
        validateCapacity(groupSize);
        int fitting = 0, groups = 0, residual = 0;
        for (Shift shift : shifts.values()) {
            int free = shift.capacity - shift.enrolled.size();
            if (free >= groupSize) fitting++;
            groups += free / groupSize;
            residual += free % groupSize;
        }
        return new GroupAvailability(groupSize, shifts.size(), fitting,
            shifts.size() - fitting, groups, residual);
    }

    /** Returns a point-in-time count of registrations, not distinct volunteers. */
    public synchronized ActionCapacity capacityForAction(String action) {
        String requested = actionKey(description(action));
        int matching = 0, capacity = 0, enrolled = 0;
        for (Shift shift : shifts.values()) {
            if (!shift.actionKey.equals(requested)) continue;
            matching++;
            capacity += shift.capacity;
            enrolled += shift.enrolled.size();
        }
        return new ActionCapacity(matching, capacity, enrolled, capacity - enrolled);
    }

    /** Summarizes every action in first-registration order without reserving places. */
    public synchronized Map<String, ActionCapacity> capacityByAction() {
        Map<String, ActionCapacity> result = new LinkedHashMap<>();
        Map<String, String> labels = new LinkedHashMap<>();
        for (Shift shift : shifts.values()) {
            String label = labels.computeIfAbsent(shift.actionKey, key -> shift.action);
            ActionCapacity current = result.getOrDefault(label, EMPTY_CAPACITY);
            int enrolled = shift.enrolled.size();
            result.put(label, new ActionCapacity(current.shifts() + 1,
                current.capacity() + shift.capacity, current.enrolled() + enrolled,
                current.available() + shift.capacity - enrolled));
        }
        return Collections.unmodifiableMap(result);
    }

    public static void main(String[] args) {
        if (args.length != 0) {
            System.err.println("Uso: java -cp out VolunteerHub");
            System.exit(2);
        }
        VolunteerHub hub = new VolunteerHub();
        hub.addShift("manha", "Mutirao de arrecadacao", 2);
        hub.enroll("manha", "pessoa-ficticia-1");
        hub.enroll("manha", "pessoa-ficticia-2");
        for (ShiftView shift : hub.listShifts()) {
            System.out.printf("%s - %s: %d inscritos, %d vagas livres%n",
                shift.id(), shift.action(), shift.enrolled(), shift.available());
        }
    }
}
