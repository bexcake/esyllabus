package kz.iqadam.esyllabus.syllabus.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

final class GradingScheme {
    private GradingScheme() {
    }

    static boolean isComplete(JsonNode content) {
        var items = content.path("gradingSchema");
        if (!items.isArray() || items.isEmpty()) return false;
        for (var item : items) {
            if (item.path("name").asText("").isBlank() || points(item).signum() <= 0) return false;
        }
        var formula = content.path("gradingFormula");
        return formula.isMissingNode() || (formula.isArray() && (formula.isEmpty() || !terms(content).isEmpty()));
    }

    static boolean usesPoints(JsonNode content) {
        return !content.path("gradingFormula").isEmpty() || StreamSupport.stream(content.path("gradingSchema").spliterator(), false)
                .anyMatch(item -> item.hasNonNull("maxPoints"));
    }

    static BigDecimal points(JsonNode item) {
        return positiveNumber(item.hasNonNull("maxPoints") ? item.path("maxPoints") : item.path("weight"));
    }

    static Map<String, BigDecimal> stageTotals(JsonNode items) {
        var totals = new LinkedHashMap<String, BigDecimal>();
        for (var item : items) {
            var stage = item.path("attestationStage").asText("");
            if (!stage.isBlank()) totals.merge(stage, points(item), BigDecimal::add);
        }
        return totals;
    }

    static List<Term> terms(JsonNode content) {
        var items = content.path("gradingSchema");
        var formula = content.path("gradingFormula");
        if (!formula.isArray() || formula.isEmpty()) return List.of();
        var stages = stageTotals(items);
        var itemsById = new LinkedHashMap<String, JsonNode>();
        for (var item : items) {
            var id = item.path("id").asText("");
            if (!id.isBlank() && itemsById.putIfAbsent(id, item) != null) return List.of();
        }
        var terms = new ArrayList<Term>();
        var used = new HashSet<List<String>>();
        for (var entry : formula) {
            var source = entry.path("source").asText("");
            var key = entry.path("key").asText("");
            var weight = positiveNumber(entry.path("weight"));
            if (key.isBlank() || weight.signum() <= 0 || !used.add(List.of(source, key))) return List.of();
            if (source.equals("stage") && stages.getOrDefault(key, BigDecimal.ZERO).signum() > 0) {
                terms.add(new Term(source, key, stages.get(key), weight));
            } else if (source.equals("item") && itemsById.containsKey(key)) {
                var item = itemsById.get(key);
                if (points(item).signum() <= 0 || item.path("name").asText("").isBlank()) return List.of();
                terms.add(new Term(source, item.path("name").asText(), points(item), weight));
            } else {
                return List.of();
            }
        }
        var sum = terms.stream().map(Term::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
        return terms.stream().map(term -> new Term(term.source(), term.label(), term.maxPoints(),
                term.weight().divide(sum, 6, RoundingMode.HALF_UP))).toList();
    }

    static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static BigDecimal positiveNumber(JsonNode node) {
        // Bounded precision keeps the numbers safe to serialize and consistent with the editor.
        var text = node.asText("");
        if (text.length() > 24 || !text.matches("[0-9]+(?:\\.[0-9]+)?(?:[Ee][+-]?[0-9]{1,2})?")) return BigDecimal.ZERO;
        var value = new BigDecimal(text).stripTrailingZeros();
        return value.scale() <= 6 && value.compareTo(BigDecimal.valueOf(999_999_999)) <= 0 ? value : BigDecimal.ZERO;
    }

    record Term(String source, String label, BigDecimal maxPoints, BigDecimal weight) {
    }
}
