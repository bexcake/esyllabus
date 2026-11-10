package kz.iqadam.esyllabus.integration.megapro;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Reads MegaPro DOC.ITEM: MARC-tagged fields separated by U+001E, subfields by U+001F. */
final class MegaProMarcRecordParser {
    private MegaProMarcRecordParser() {
    }

    static MegaProCatalogRecord parse(String item) {
        var fields = fields(item);
        var title = first(fields, "245", 'a');
        var subtitle = first(fields, "245", 'b');
        if (title != null && subtitle != null) {
            title += title.endsWith(":") ? " " + subtitle : " : " + subtitle;
        }
        var authors = values(fields, Set.of("100", "110", "111", "700", "710", "711"), 'a');
        var author = authors.isEmpty() ? first(fields, "245", 'c') : String.join("; ", authors);
        var identifiers = values(fields, Set.of("020"), 'a');
        if (identifiers.isEmpty()) {
            identifiers = values(fields, Set.of("022"), 'a');
        }
        var year = fields.stream()
                .filter(f -> f.tag().equals("264") && f.header().length() >= 5 && f.header().charAt(4) == '1')
                .map(f -> f.first('c')).filter(v -> v != null).findFirst()
                .orElseGet(() -> first(fields, "260", 'c'));
        var languages = values(fields, Set.of("041"), 'a');
        if (languages.isEmpty()) {
            for (var field : fields) {
                if (!field.tag().equals("008")) continue;
                var control = field.controlValue();
                if (control != null && control.length() >= 38) {
                    var code = clean(control.substring(35, 38));
                    if (code != null && code.matches("[a-z]{3}")) languages.add(code);
                }
            }
        }
        var urls = values(fields, Set.of("856"), 'u');
        var url = urls.stream().filter(MegaProMarcRecordParser::webUrl).findFirst().orElse(null);
        var tags = values(fields, Set.of("650", "653"), 'a');
        return new MegaProCatalogRecord(null, title, author,
                identifiers.isEmpty() ? null : String.join(" / ", identifiers), year,
                languages.isEmpty() ? null : String.join(" / ", languages),
                first(fields, "245", 'h'), url, null,
                tags.isEmpty() ? null : String.join("|", tags));
    }

    private static List<Field> fields(String item) {
        var result = new ArrayList<Field>();
        if (item == null || item.isBlank()) return result;
        for (var raw : item.split("\u001e", -1)) {
            if (raw.isBlank()) continue;
            var parts = raw.split("\u001f", -1);
            var header = parts[0].stripLeading();
            if (header.length() < 3 || !header.substring(0, 3).matches("[0-9]{3}")) {
                throw new IllegalStateException("Invalid MegaPro MARC field header");
            }
            var subfields = new ArrayList<Subfield>();
            for (int i = 1; i < parts.length; i++) {
                if (!parts[i].isEmpty()) subfields.add(new Subfield(parts[i].charAt(0), parts[i].substring(1)));
            }
            result.add(new Field(header.substring(0, 3), header, subfields));
        }
        return result;
    }

    private static LinkedHashSet<String> values(List<Field> fields, Set<String> tags, char code) {
        var result = new LinkedHashSet<String>();
        for (var field : fields) {
            if (!tags.contains(field.tag())) continue;
            for (var subfield : field.subfields()) {
                var value = clean(subfield.value());
                if (subfield.code() == code && value != null) result.add(value);
            }
        }
        return result;
    }

    private static String first(List<Field> fields, String tag, char code) {
        return values(fields, Set.of(tag), code).stream().findFirst().orElse(null);
    }

    private static String clean(String value) {
        if (value == null) return null;
        var normalized = value.replaceAll("[\\p{Cc}\\s]+", " ").trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private static boolean webUrl(String value) {
        try {
            var uri = URI.create(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private record Subfield(char code, String value) {
    }

    private record Field(String tag, String header, List<Subfield> subfields) {
        String first(char code) {
            return subfields.stream().filter(s -> s.code() == code).map(s -> clean(s.value()))
                    .filter(v -> v != null).findFirst().orElse(null);
        }

        String controlValue() {
            // MegaPro stores control fields as subfield '0'; retain positional spaces in 008.
            return subfields.stream().filter(s -> s.code() == '0').map(Subfield::value)
                    .findFirst().orElse(header.length() > 3 ? header.substring(3).stripLeading() : null);
        }
    }
}
