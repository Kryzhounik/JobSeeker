package com.seeker.guifx;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.Scene;
import javafx.scene.control.skin.TableColumnHeader;
import javafx.scene.control.skin.TableViewSkin;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;
import javafx.scene.Node;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class JobSortingTest {
    @BeforeAll static void startFx() {
        Platform.startup(() -> { });
    }
    @AfterAll static void stopFx() { Platform.exit(); }

    @Test void defaultOrderAndPromotingColumns() throws Exception {
        FxTestSupport.run(() -> {
            Fixture fixture = new Fixture();
            assertEquals(JobSorting.DEFAULT_ORDER.stream().map(key -> key + "Column").toList(),
                    fixture.table.getSortOrder().stream().map(TableColumn::getId).toList());
            for (int i = 0; i < JobSorting.DEFAULT_ORDER.size(); i++) {
                String key = JobSorting.DEFAULT_ORDER.get(i);
                TableColumn<JobRecord, String> column = fixture.columns.get(key + "Column");
                assertEquals(descending(key) ? TableColumn.SortType.DESCENDING
                                : TableColumn.SortType.ASCENDING, column.getSortType(), key);
            }
            TableColumn<JobRecord, String> score = fixture.columns.get("scoreColumn");
            var directions = fixture.table.getSortOrder().stream().map(TableColumn::getSortType).toList();
            TableColumn<JobRecord, String> c = fixture.column("company");
            TableColumn<JobRecord, String> a = fixture.column("title");
            TableColumn<JobRecord, String> b = fixture.column("reasonCode");
            fixture.table.getSortOrder().setAll(a, b, c, score);
            fixture.sorting.promote(c);
            assertEquals(List.of("companyColumn", "titleColumn", "reasonCodeColumn", "scoreColumn"),
                    fixture.table.getSortOrder().stream().map(TableColumn::getId).toList());
            assertEquals(directions.get(JobSorting.DEFAULT_ORDER.indexOf("company")), c.getSortType());
            assertEquals(directions.get(JobSorting.DEFAULT_ORDER.indexOf("title")), a.getSortType());
            assertEquals(directions.get(JobSorting.DEFAULT_ORDER.indexOf("reasonCode")), b.getSortType());
            fixture.sorting.promote(score);
            assertEquals(TableColumn.SortType.DESCENDING, score.getSortType());
            fixture.sorting.promote(score);
            assertEquals(TableColumn.SortType.ASCENDING, score.getSortType());
            fixture.table.getSortOrder().setAll(a, b, c, score);
            fixture.sorting.promote(a);
            assertEquals(List.of(a, b, c, score), fixture.table.getSortOrder());
            assertEquals(4, fixture.table.getSortOrder().size());
            return null;
        });
    }

    @Test void headerReleasePromotesAndConsumesOriginalAfterNativeCleanup() throws Exception {
        FxTestSupport.run(() -> {
            Fixture f = new Fixture();
            VBox root = new VBox(f.table);
            new Scene(root, 900, 300);
            root.applyCss();
            root.layout();
            TableViewSkin<?> skin = (TableViewSkin<?>) f.table.getSkin();
            TableColumnHeader header = findHeader(skin.getNode(), f.column("company"));
            assertNotNull(header);
            MouseEvent release = new MouseEvent(MouseEvent.MOUSE_RELEASED, 1, 1, 1, 1,
                    MouseButton.PRIMARY, 1, false, false, false, false,
                    false, false, false, false, false, true, null);
            header.fireEvent(release);
            assertSame(f.column("company"), f.table.getSortOrder().getFirst());
            assertEquals(TableColumn.SortType.ASCENDING, f.column("company").getSortType());
            MouseEvent shiftRelease = new MouseEvent(MouseEvent.MOUSE_RELEASED, 1, 1, 1, 1,
                    MouseButton.PRIMARY, 1, true, false, false, false,
                    false, false, false, false, false, true, null);
            header.fireEvent(shiftRelease);
            assertEquals(TableColumn.SortType.DESCENDING, f.column("company").getSortType());
            assertSame(f.column("company"), f.table.getSortOrder().getFirst());
            assertEquals(JobSorting.DEFAULT_ORDER.size(), f.table.getSortOrder().size());
            return null;
        });
    }

    private static TableColumnHeader findHeader(Node node, TableColumn<JobRecord, String> target) {
        if (node instanceof TableColumnHeader header && header.getTableColumn() == target) return header;
        for (Node child : node.lookupAll(".column-header")) {
            if (child instanceof TableColumnHeader header && header.getTableColumn() == target) return header;
        }
        return null;
    }

    @Test void comparatorRulesBlanksAndSalaryText() throws Exception {
        FxTestSupport.run(() -> {
            Fixture f = new Fixture();
            assertOrder(f, "language", rows(language("English C1, German A2"), language("French B2")),
                    1, 0);
            assertOrder(f, "language", rows(language(""), language("English C2")), 0, 1);
            f.sorting.promote(f.column("language"));
            assertEquals(TableColumn.SortType.DESCENDING, f.column("language").getSortType());
            assertOrder(f, "language", rows(language(""), language("English C2")), 0, 1);
            assertOrder(f, "salary", rows(salary(""), salary("$100")), 1, 0);
            f.column("salary").setSortType(TableColumn.SortType.DESCENDING);
            assertOrder(f, "salary", rows(salary(""), salary("$100")), 1, 0);
            f.column("salary").setSortType(TableColumn.SortType.ASCENDING);
            assertOrder(f, "salary", rows(salary("$20k"), salary("$5k")), 0, 1);
            assertOrder(f, "status", rows(status("New"), status("Postponed"), status("Applied"), status("Checked")),
                    0, 1, 2, 3);
            assertOrder(f, "role", rows(role("backend"), role("fullstack"), role("data"), role("frontend"),
                    role("automation"), role("support"), role("devops"), role("ml_ai"), role("mobile"), role("qa"),
                    role("product"), role("artist"), role("other")), sequence(13));
            assertOrder(f, "seniority", rows(seniority("senior"), seniority("middle"), seniority("lead"),
                    seniority("unknown"), seniority("junior"), seniority("intern")), sequence(6));
            assertOrder(f, "reasonCode", rows(reason("zeta"), reason("ok"), reason("alpha")), 1, 2, 0);
            assertOrder(f, "added", rows(added("01.01.2025"), added("01.01.2026")), 1, 0);
            assertOrder(f, "score", rows(score("2"), score("10")), 1, 0);
            assertOrder(f, "fit", rows(fit("2"), fit("10")), 1, 0);
            assertOrder(f, "interest", rows(interest("2"), interest("10")), 1, 0);
            assertOrder(f, "company", rows(company("zeta"), company("Alpha")), 1, 0);
            assertOrder(f, "title", rows(title("zeta"), title("Alpha")), 1, 0);
            return null;
        });
    }

    @Test void geographyUsesLiveSnapshotsAndKeepsSpecialGroups() throws Exception {
        FxTestSupport.run(() -> {
            Fixture f = new Fixture();
            f.sorting.updateGeography(new JobSortGeography(Map.of("Large", 8, "Small", 2),
                    Map.of("Paris", 7, "Berlin", 3)));
            assertOrder(f, "location", rows(row("Small"), row("Large")), 1, 0);
            assertOrder(f, "remote", rows(remote("Small"), remote("Large"), remote("EMEA"), remote("worldwide")),
                    3, 2, 1, 0);
            assertOrder(f, "relocation", rows(relocation("NO"), relocation("unknown"), relocation("Berlin"),
                    relocation("Paris")), 3, 2, 1, 0);
            f.sorting.updateGeography(new JobSortGeography(Map.of("Large", 1, "Small", 10),
                    Map.of("Paris", 1, "Berlin", 9)));
            assertOrder(f, "location", rows(row("Small"), row("Large")), 0, 1);
            assertOrder(f, "relocation", rows(relocation("Berlin"), relocation("Paris")), 0, 1);
            return null;
        });
    }

    private static void assertOrder(Fixture f, String key, List<JobRecord> values, int... expected) {
        f.table.getSortOrder().setAll(f.column(key));
        var comparator = f.sorting.comparator();
        assertEquals(java.util.Arrays.stream(expected).boxed().toList(),
                values.stream().sorted(comparator).map(values::indexOf).toList(), key);
    }

    private static List<JobRecord> rows(JobRecord... rows) { return List.of(rows); }
    private static int[] sequence(int count) { return java.util.stream.IntStream.range(0, count).toArray(); }
    private static JobRecord row() {
        String[] values = new String[15];
        java.util.Arrays.fill(values, "x");
        values[0] = "1"; values[1] = "1"; values[2] = "1"; values[3] = "New";
        values[4] = "preferred"; values[5] = "NO"; values[6] = "Large"; values[7] = "Company";
        values[8] = "Title"; values[9] = "backend"; values[10] = "senior"; values[11] = "English B1";
        values[12] = "$10"; values[13] = "01.01.2026"; values[14] = "ok";
        return new JobRecord(1, values[0], values[1], values[2], values[3], values[4], values[5], values[6],
                values[7], values[8], values[9], values[10], values[11], values[12], values[13], values[14],
                "", "", "", "", false, false, null, null);
    }
    private static int nextId = 0;
    private static JobRecord row(String value) { return copy(row(), null, null, value, null, "location"); }
    private static JobRecord remote(String value) { return copy(row(), value, null, null, null); }
    private static JobRecord relocation(String value) { return copy(row(), null, value, null, null); }
    private static JobRecord language(String value) { return copy(row(), null, null, null, value); }
    private static JobRecord salary(String value) { return copy(row(), null, null, value, null, "salary"); }
    private static JobRecord status(String value) { return copy(row(), null, null, value, null, "status"); }
    private static JobRecord role(String value) { return copy(row(), null, null, value, null, "role"); }
    private static JobRecord seniority(String value) { return copy(row(), null, null, value, null, "seniority"); }
    private static JobRecord reason(String value) { return copy(row(), null, null, value, null, "reason"); }
    private static JobRecord added(String value) { return copy(row(), null, null, value, null, "added"); }
    private static JobRecord score(String value) { return copy(row(), null, null, value, null, "score"); }
    private static JobRecord fit(String value) { return copy(row(), null, null, value, null, "fit"); }
    private static JobRecord interest(String value) { return copy(row(), null, null, value, null, "interest"); }
    private static JobRecord company(String value) { return copy(row(), null, null, value, null, "company"); }
    private static JobRecord title(String value) { return copy(row(), null, null, value, null, "title"); }
    private static JobRecord copy(JobRecord r, String remote, String relocation, String value, String language) {
        return copy(r, remote, relocation, value, language, "location");
    }
    private static JobRecord copy(JobRecord r, String remote, String relocation, String value,
                                  String language, String field) {
        String score = field.equals("score") ? value : r.score();
        String fit = field.equals("fit") ? value : r.fit();
        String interest = field.equals("interest") ? value : r.interest();
        String status = field.equals("status") ? value : r.status();
        String location = field.equals("location") ? value : r.location();
        String company = field.equals("company") ? value : r.companyDisplay();
        String title = field.equals("title") ? value : r.title();
        String role = field.equals("role") ? value : r.role();
        String seniority = field.equals("seniority") ? value : r.seniority();
        String salary = field.equals("salary") ? value : r.salary();
        String added = field.equals("added") ? value : r.addedAt();
        String reason = field.equals("reason") ? value : r.reasonCode();
        return new JobRecord(++nextId, score, fit, interest, status,
                remote == null ? r.remoteScope() : remote, relocation == null ? r.relocation() : relocation,
                location, company, title, role, seniority, language == null ? r.language() : language,
                salary, added, reason, r.reason(), r.companyId(), r.applicationId(),
                r.sourceUrl(), r.easyApply(), r.hasGptEvaluation(), r.duplicateParent(), r.contextForJobId());
    }

    private static final class Fixture {
        final TableView<JobRecord> table = new TableView<>();
        final Map<String, TableColumn<JobRecord, String>> columns = new LinkedHashMap<>();
        final JobSorting sorting;
        Fixture() {
            Map<String, Function<JobRecord, String>> values = Map.ofEntries(
                    Map.entry("id", job -> Integer.toString(job.jobId())),
                    Map.entry("score", JobRecord::score), Map.entry("fit", JobRecord::fit),
                    Map.entry("added", JobRecord::addedAt), Map.entry("status", JobRecord::status),
                    Map.entry("interest", JobRecord::interest), Map.entry("location", JobRecord::location),
                    Map.entry("remote", JobRecord::remoteScope), Map.entry("relocation", JobRecord::relocation),
                    Map.entry("salary", JobRecord::salary), Map.entry("language", JobRecord::language),
                    Map.entry("role", JobRecord::role), Map.entry("seniority", JobRecord::seniority),
                    Map.entry("company", JobRecord::companyDisplay), Map.entry("title", JobRecord::title),
                    Map.entry("reasonCode", JobRecord::reasonCode));
            values.forEach((key, getter) -> {
                TableColumn<JobRecord, String> column = new TableColumn<>(key);
                column.setId(key + "Column");
                column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(getter.apply(cell.getValue())));
                table.getColumns().add(column);
                columns.put(column.getId(), column);
            });
            sorting = new JobSorting(table, columns);
        }
        TableColumn<JobRecord, String> column(String key) { return columns.get(key + "Column"); }
    }

    private static boolean descending(String key) { return List.of("score", "fit", "interest", "added").contains(key); }
}
