package com.seeker.guifx;

import javafx.scene.Node;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.skin.TableColumnHeader;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Pattern;

final class JobSorting {
    static final List<String> DEFAULT_ORDER = List.of("score", "fit", "added", "status", "interest",
            "location", "remote", "relocation", "salary", "language", "role", "seniority",
            "company", "title", "reasonCode");
    private static final Pattern LEVEL = Pattern.compile("(?i)\\b([ABC][12])\\b");
    private static final List<String> LEVELS = List.of("A1", "A2", "B1", "B2", "C1", "C2");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private final TableView<JobRecord> table;
    private final Map<String, TableColumn<JobRecord, String>> columns;
    private JobSortGeography geography = new JobSortGeography(Map.of(), Map.of());

    JobSorting(TableView<JobRecord> table, Map<String, TableColumn<JobRecord, String>> columns) {
        this.table = table;
        this.columns = columns;
        configureComparators();
        List<TableColumn<JobRecord, ?>> order = new ArrayList<>();
        for (String key : DEFAULT_ORDER) {
            var column = column(key);
            column.setSortType(Set.of("score", "fit", "interest", "added").contains(key)
                    ? TableColumn.SortType.DESCENDING : TableColumn.SortType.ASCENDING);
            order.add(column);
        }
        table.getSortOrder().setAll(order);
        table.addEventFilter(MouseEvent.MOUSE_RELEASED, this::promoteColumn);
    }

    void updateGeography(JobSortGeography geography) { this.geography = geography; }

    private TableColumn<JobRecord, String> column(String key) { return columns.get(key + "Column"); }

    private void configureComparators() {
        columns.values().forEach(column -> column.setComparator(String.CASE_INSENSITIVE_ORDER));
        for (String key : List.of("id", "score", "fit", "interest")) {
            column(key).setComparator(Comparator.comparingLong(Long::parseLong));
        }
        column("added").setComparator(Comparator.comparing(value -> LocalDate.parse(value, DATE)));
        column("status").setComparator(ranked("New", "Postponed", "Applied", "Checked", "Closed"));
        column("role").setComparator(ranked("backend", "fullstack", "data", "frontend", "automation",
                "support", "devops", "ml_ai", "mobile", "qa", "product", "artist", "other"));
        column("seniority").setComparator(ranked("senior", "middle", "lead", "unknown", "junior", "intern"));
        column("language").setComparator(Comparator.comparingInt(JobSorting::languageLevel));
        column("reasonCode").setComparator(Comparator.comparingInt(
                (String value) -> value.equalsIgnoreCase("ok") ? 0 : 1).thenComparing(String.CASE_INSENSITIVE_ORDER));
        column("salary").setComparator(salaryComparator());
        column("location").setComparator((a, b) -> Integer.compare(locationWeight(b), locationWeight(a)));
        column("remote").setComparator(Comparator.comparingInt(JobSorting::remoteGroup)
                .thenComparing((a, b) -> Integer.compare(locationWeight(b), locationWeight(a))));
        column("relocation").setComparator(Comparator.comparingInt(JobSorting::relocationGroup)
                .thenComparing((a, b) -> Integer.compare(
                        geography.relocation().getOrDefault(b, 0), geography.relocation().getOrDefault(a, 0))));
    }

    static Comparator<String> salaryComparator() { return String.CASE_INSENSITIVE_ORDER; }

    static Comparator<String> ranked(String... values) {
        List<String> order = Arrays.stream(values).map(value -> value.toLowerCase(Locale.ROOT)).toList();
        return Comparator.comparingInt((String value) -> {
            int index = order.indexOf(value.toLowerCase(Locale.ROOT));
            return index < 0 ? order.size() : index;
        });
    }

    static int languageLevel(String value) {
        var matches = LEVEL.matcher(value);
        int highest = -1;
        while (matches.find()) highest = Math.max(highest, LEVELS.indexOf(matches.group(1).toUpperCase(Locale.ROOT)));
        return highest < 0 ? LEVELS.size() : highest;
    }

    private int locationWeight(String value) { return geography.locations().getOrDefault(value, 0); }
    private static int remoteGroup(String value) {
        if (value.equalsIgnoreCase("worldwide")) return 0;
        if (value.equalsIgnoreCase("EMEA")) return 1;
        return 2;
    }
    private static int relocationGroup(String value) {
        if (value.equalsIgnoreCase("unknown")) return 1;
        if (value.equalsIgnoreCase("NO")) return 2;
        return 0;
    }

    Comparator<JobRecord> comparator() {
        List<TableColumn<JobRecord, ?>> order = List.copyOf(table.getSortOrder());
        return (a, b) -> {
            for (var raw : order) {
                @SuppressWarnings("unchecked")
                var column = (TableColumn<JobRecord, String>) raw;
                String left = column.getCellData(a);
                String right = column.getCellData(b);
                int result = compare(column, left, right);
                if (result != 0) return result;
            }
            return 0;
        };
    }

    private int compare(TableColumn<JobRecord, String> column, String left, String right) {
        boolean a = left == null || left.isBlank();
        boolean b = right == null || right.isBlank();
        if (a || b) {
            int result = Boolean.compare(a, b);
            return column == column("language") ? -result : result;
        }
        int result = column.getComparator().compare(left, right);
        return column.getSortType() == TableColumn.SortType.DESCENDING ? -Integer.signum(result) : result;
    }

    private void promoteColumn(MouseEvent event) {
        if (event.getButton() != MouseButton.PRIMARY || event.isShiftDown() || !event.isStillSincePress()) return;
        Node node = event.getTarget() instanceof Node target ? target : null;
        while (node != null && !(node instanceof TableColumnHeader)) node = node.getParent();
        if (!(node instanceof TableColumnHeader header)) return;
        var raw = header.getTableColumn();
        if (raw == null || !raw.getColumns().isEmpty() || !raw.isSortable()) return;
        var column = columns.get(raw.getId());
        if (column == null) return;
        // Preserve JavaFX's header-release cleanup while suppressing its single-column sort.
        MouseEvent cleanup = event.copyFor(header, header);
        cleanup.consume();
        header.getOnMouseReleased().handle(cleanup);
        promote(column);
        event.consume();
    }

    void promote(TableColumn<JobRecord, String> column) {
        var order = new ArrayList<>(table.getSortOrder());
        if (!order.isEmpty() && order.getFirst() == column) {
            column.setSortType(column.getSortType() == TableColumn.SortType.ASCENDING
                    ? TableColumn.SortType.DESCENDING : TableColumn.SortType.ASCENDING);
        } else {
            order.remove(column);
            order.addFirst(column);
            table.getSortOrder().setAll(order);
        }
    }
}
