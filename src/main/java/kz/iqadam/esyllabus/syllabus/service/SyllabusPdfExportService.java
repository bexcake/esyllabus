package kz.iqadam.esyllabus.syllabus.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.svgsupport.BatikSVGDrawer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import kz.iqadam.esyllabus.directory.service.DirectoryService;
import kz.iqadam.esyllabus.security.CurrentUser;
import kz.iqadam.esyllabus.syllabus.api.SyllabusResponse;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SyllabusPdfExportService {

    private static final String OFFICIAL_LOGO_SVG = loadOfficialLogo();
    private static final DateTimeFormatter APPROVAL_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")
            .withZone(ZoneId.of("Asia/Almaty"));

    private final SyllabusService syllabusService;
    private final DirectoryService directoryService;
    private final SyllabusSectionPolicyService sectionPolicyService;

    public SyllabusPdfExportService(SyllabusService syllabusService, DirectoryService directoryService, SyllabusSectionPolicyService sectionPolicyService) {
        this.syllabusService = syllabusService;
        this.directoryService = directoryService;
        this.sectionPolicyService = sectionPolicyService;
    }

    public byte[] exportSyllabus(CurrentUser user, String syllabusId) {
        return exportSyllabus(user, syllabusId, "en");
    }

    public byte[] exportSyllabus(CurrentUser user, String syllabusId, String languageCode) {
        SyllabusResponse syllabus = syllabusService.getSyllabus(user, syllabusId);
        var language = ExportLanguage.from(languageCode);
        var html = buildHtml(syllabus, language);

        try (var output = new ByteArrayOutputStream()) {
            var builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.useSVGDrawer(new BatikSVGDrawer());
            registerFonts(builder);
            builder.withHtmlContent(html, null);
            builder.toStream(output);
            builder.run();
            return output.toByteArray();
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to export syllabus to PDF");
        }
    }

    private String buildHtml(SyllabusResponse syllabus, ExportLanguage language) {
        var content = sectionPolicyService.visibleContent(syllabus.content(), syllabus.sectionPolicy());
        var html = new StringBuilder(32_000);

        var documentStart = """
                <!DOCTYPE html>
                <html lang="__LANG__">
                <head>
                    <meta charset="UTF-8" />
                    <style>
                        @page {
                            size: A4;
                            margin: 15mm 13mm 14mm 13mm;
                            @bottom-center {
                                content: "__PAGE__ " counter(page) " __OF__ " counter(pages);
                                font-family: "DejaVu Serif", "Times New Roman", serif;
                                font-size: 8pt;
                                color: #444;
                            }
                        }
                        * { box-sizing: border-box; }
                        body {
                            font-family: "DejaVu Serif", "Times New Roman", serif;
                            color: #111;
                            font-size: 10.2pt;
                            line-height: 1.22;
                        }
                        .topline { border-top: 1.2px solid #111; height: 1px; margin-bottom: 18px; }
                        .header { min-height: 96px; position: relative; }
                        .brand { position: absolute; left: 0; top: 4px; width: 132px; height: 70px; }
                        .brand svg { display: block; width: 132px; height: 70px; }
                        .approval {
                            position: absolute;
                            right: 0;
                            top: 0;
                            width: 240px;
                            text-align: center;
                            font-size: 11pt;
                            line-height: 1.25;
                        }
                        .signature-line { border-bottom: 1px solid #111; height: 18px; margin: 1px 18px 2px; }
                        .title { text-align: center; margin: 26px 0 12px; }
                        .title h1 { margin: 0; font-size: 14.5pt; }
                        .title h2 { margin: 2px 0 0; font-size: 13pt; }
                        table { border-collapse: collapse; width: 100%; }
                        th, td { word-wrap: break-word; }
                        thead { display: table-header-group; }
                        tfoot { display: table-footer-group; }
                        tr { page-break-inside: avoid; }
                        .syllabus-table {
                            -fs-table-paginate: paginate;
                            table-layout: fixed;
                            border: 1.2px solid #111;
                            margin-bottom: 10px;
                        }
                        .schedule-table { page-break-before: always; }
                        .schedule-table th { font-size: 9.4pt; }
                        .abbreviations-table,
                        .section-collection { page-break-inside: avoid; }
                        .syllabus-table th,
                        .syllabus-table td {
                            border: 0.8px solid #111;
                            padding: 4px 6px;
                            vertical-align: top;
                        }
                        .section-title {
                            text-align: center;
                            font-weight: bold;
                            background: #f5f5f5;
                            font-size: 10.6pt;
                        }
                        .label { width: 25%; }
                        .value { width: 75%; }
                        .numbered-label { width: 25%; }
                        .nested { table-layout: fixed; font-size: 9.4pt; margin: 3px 0; }
                        .nested th, .nested td { border: 0.7px solid #111; padding: 3px 4px; text-align: left; vertical-align: top; }
                        .nested th { font-weight: bold; text-align: center; }
                        .center { text-align: center; }
                        p { margin: 0 0 4px; }
                        ul, ol { margin: 0 0 4px 18px; padding: 0; }
                        li { margin-bottom: 2px; }
                        .small { font-size: 9pt; }
                        .muted { color: #444; }
                        .page-break { page-break-before: always; }
                    </style>
                </head>
                <body>
                """
                .replace("__LANG__", language.code)
                .replace("__PAGE__", language.text("Страница", "Бет", "Page"))
                .replace("__OF__", language.text("из", "/", "of"));
        html.append(documentStart);

        appendHeader(html, syllabus, content, directorDisplayName(syllabus, content), language);
        appendGeneralInformation(html, syllabus, content, language);
        appendCourseOutcomes(html, content, language, syllabus.sectionPolicy());
        appendAbbreviations(html, content.path("abbreviations"), language);
        appendSchedule(html, content, language);
        appendCustomSections(html, content, language);

        html.append("""
                </body>
                </html>
                """);
        return html.toString();
    }

    private void appendHeader(
            StringBuilder html,
            SyllabusResponse syllabus,
            JsonNode content,
            String directorName,
            ExportLanguage language
    ) {
        var published = "Published".equalsIgnoreCase(syllabus.status());
        html.append("""
                <div class="topline"></div>
                <div class="header">
                    <div class="brand">
                """);
        html.append(OFFICIAL_LOGO_SVG);
        html.append("""
                    </div>
                    <div class="approval">
                """);
        html.append(published
                ? "<strong>&#171;" + escape(language.text("Утверждено", "Бекітілді", "Approved")) + "&#187;</strong><br />"
                : "<strong>&#171;" + escape(language.text("На утверждение", "Бекітуге", "For approval")) + "&#187;</strong><br />");
        html.append(escape(approvalRole(directorName, language))).append("<br />");
        if (published && syllabus.updatedAt() != null) {
            html.append("<div class=\"signature-line\"></div><span class=\"small\">")
                    .append(escape(language.text("Утверждено электронной подписью", "Электрондық түрде бекітілді", "Approved electronically")))
                    .append("</span><br />")
                    .append(escape(APPROVAL_DATE.format(syllabus.updatedAt())));
        } else {
            html.append("<div class=\"signature-line\"></div>&#171;____&#187; __________ 20____");
        }
        html.append("""
                    </div>
                </div>
                <div class="title">
                    <h1>""");
        html.append(escape(language.text("Силлабус", "Силлабус", "Syllabus")));
        html.append("</h1><h2>").append(escape(language.text("Академический год", "Академиялық жыл", "Academic Year"))).append("&#160;");
        html.append(escape(text(content, "academicYear", "20__ - 20__")));
        html.append("""
                    </h2>
                </div>
                """);
    }

    private void appendGeneralInformation(
            StringBuilder html,
            SyllabusResponse syllabus,
            JsonNode content,
            ExportLanguage language
    ) {
        html.append("""
                <table class="syllabus-table">
                    <colgroup>
                        <col class="label" />
                        <col class="value" />
                    </colgroup>
                    <thead><tr><th colspan="2" class="section-title">__SECTION__</th></tr></thead>
                    <tbody>
                """.replace("__SECTION__", escape(language.text(
                "1. Общая информация",
                "1. Жалпы ақпарат",
                "1. General information"
        ))));
        appendRow(html, language.text("Код дисциплины", "Пән коды", "Course Code"), text(content, "code", ""), language);
        appendRow(html, language.text("Название дисциплины", "Пән атауы", "Course Title"), localizedText(content, language, "title", syllabus.id()), language);
        appendRow(html, language.text(
                "Уровень образования /<br />образовательная программа / место в учебном плане",
                "Білім деңгейі /<br />білім беру бағдарламасы / оқу жоспарындағы орны",
                "Degree Cycle (Level)/<br />Major / Relation to curriculum"
        ), degreeAndProgram(content, language), language);
        appendRow(html, language.text("Курс, триместр", "Курс, триместр", "Year, trimester"), yearAndTrimester(content, language), language);
        appendRow(html, language.text("Язык обучения", "Оқыту тілі", "Language of Instruction"), directoryValue(text(content, "languageOfInstruction", ""), language), language);
        if (sectionEnabled(syllabus.sectionPolicy(), "instructors")) {
            appendRow(html, language.text(
                    "Лектор(ы) / преподаватель(и) /<br />контактная информация",
                    "Лектор(лар) / оқытушы(лар) /<br />байланыс ақпараты",
                    "Lecturer(s) / Instructors /<br />Instructor Contact Information"
            ), instructors(content.path("instructors"), syllabus.ownerEmail()), language);
        }
        if (sectionEnabled(syllabus.sectionPolicy(), "credits-workload")) {
            appendRow(html, language.text("Количество кредитов", "Кредит саны", "Number of Credits"), numberText(content.path("credits"), "0"), language);
            appendRowHtml(html, language.text(
                    "Трудоемкость компонентов курса<br />и кредитов за триместр",
                    "Курс компоненттерінің жүктемесі<br />және триместр кредиттері",
                    "Workload of course components<br />and credits per trimester"
            ), workloadTable(content.path("workload"), content.path("credits"), language));
        }
        if (sectionEnabled(syllabus.sectionPolicy(), "prerequisites-postrequisites")) {
            appendRow(html, language.text("Пререквизиты", "Пререквизиттер", "Prerequisites"), localizedText(content, language, "prerequisites", ""), language);
            appendRow(html, language.text("Постреквизиты", "Постреквизиттер", "Post requisites"), firstNonBlank(
                    localizedText(content, language, "postrequisites", ""),
                    text(content, "post requisites", "")
            ), language);
        }
        html.append("</tbody></table>");
    }

    private void appendCourseOutcomes(StringBuilder html, JsonNode content, ExportLanguage language, SyllabusSectionPolicyResponse policy) {
        if (policy.sections().stream().noneMatch(rule -> rule.enabled() && java.util.Set.of(
                "overview", "goals", "learning-outcomes", "teaching-methods", "grading-schema", "academic-integrity",
                "resources", "technology-employed", "course-policies", "weekly-plan", "detailed-plan", "inclusion-statements").contains(rule.key()))) return;
        html.append("""
                <table class="syllabus-table">
                    <colgroup>
                        <col class="numbered-label" />
                        <col class="value" />
                    </colgroup>
                    <thead><tr><th colspan="2" class="section-title">__SECTION__</th></tr></thead>
                    <tbody>
                """.replace("__SECTION__", escape(language.text(
                "2. Цель, задачи и результаты обучения по дисциплине",
                "2. Пәннің мақсаты, міндеттері және оқу нәтижелері",
                "2. Goals, objectives and learning outcomes of the course"
        ))));
        if (sectionEnabled(policy, "overview")) {
            appendNumberedRow(html, "1.", language.text("Описание дисциплины", "Пән сипаттамасы", "Course Overview / Description"), renderText(localizedText(content, language, "overview", ""), language));
        }
        if (sectionEnabled(policy, "goals")) {
            appendNumberedRow(html, "2.", language.text("Цели обучения", "Оқу мақсаттары", "Course Learning Goals"), renderList(localizedNode(content, language, "goals"), language.notProvided(), language));
        }
        if (sectionEnabled(policy, "learning-outcomes")) {
            appendNumberedRow(html, "3.", language.text("Результаты обучения", "Оқу нәтижелері", "Course Learning Outcomes"), renderList(localizedNode(content, language, "learningOutcomes"), language.notProvided(), language));
        }
        if (sectionEnabled(policy, "teaching-methods")) {
            appendNumberedRow(html, "4.", language.text("Методы и формы обучения", "Оқыту әдістері мен нысандары", "Methods / forms of teaching"), renderList(localizedNode(content, language, "teachingMethods"), defaultTeachingMethods(language), language));
        }
        if (sectionEnabled(policy, "grading-schema")) {
            appendNumberedRow(html, "5.", language.text("Задания и система оценивания", "Тапсырмалар және бағалау жүйесі", "Coursework and Grading Scheme"), renderGradingSchema(content, language));
        }
        if (sectionEnabled(policy, "academic-integrity")) {
            appendNumberedRow(html, "6.", language.text("Академическая честность", "Академиялық адалдық", "Academic Integrity"), renderText(firstNonBlank(
                    localizedText(content, language, "academicIntegrity", ""),
                    defaultAcademicIntegrity(language)
            ), language));
        }
        if (sectionEnabled(policy, "resources")) {
            appendNumberedRow(html, "7.", language.text("Учебные ресурсы", "Оқу ресурстары", "Learning resources"), renderResources(content.path("resources"), language));
        }
        if (sectionEnabled(policy, "technology-employed")) {
            appendNumberedRow(html, "8.", language.text("Используемые технологии", "Қолданылатын технологиялар", "Technology employed"), renderList(
                    localizedNode(content, language, "technologyEmployed"),
                    language.text("Система управления обучением: Moodle (moodle.astanait.edu.kz).", "Оқытуды басқару жүйесі: Moodle (moodle.astanait.edu.kz).", "Learning Management System: Moodle (moodle.astanait.edu.kz)."),
                    language
            ));
        }
        if (sectionEnabled(policy, "course-policies")) {
            appendNumberedRow(html, "9.", language.text("Политики дисциплины", "Пән саясаты", "Course Policies"), renderCoursePolicies(content, language));
        }
        if ((sectionEnabled(policy, "weekly-plan") || sectionEnabled(policy, "detailed-plan"))) {
            appendNumberedRow(html, "10.", language.text("Расписание дисциплины", "Пән кестесі", "Course Schedule"), renderText(language.text(
                    "См. раздел «Расписание дисциплины» ниже.",
                    "Төмендегі «Пән кестесі» бөлімін қараңыз.",
                    "See the Course Schedule section below."
            ), language));
        }
        if (sectionEnabled(policy, "inclusion-statements")) {
            appendNumberedRow(html, "11.", language.text("Инклюзивность", "Инклюзивтілік қағидалары", "Syllabus Inclusion Statements"), renderText(firstNonBlank(
                    localizedText(content, language, "inclusionStatements", ""),
                    defaultInclusionStatements(language)
            ), language));
        }
        html.append("</tbody></table>");
    }

    private boolean sectionEnabled(SyllabusSectionPolicyResponse policy, String key) {
        return policy.sections().stream().filter(rule -> key.equals(rule.key())).findFirst()
                .map(SyllabusSectionPolicyResponse.SectionRule::enabled).orElse(true);
    }

    private void appendAbbreviations(StringBuilder html, JsonNode abbreviations, ExportLanguage language) {
        if (!abbreviations.isArray() || abbreviations.isEmpty()) {
            return;
        }
        html.append("""
                <table class="syllabus-table abbreviations-table">
                    <colgroup><col style="width: 8%" /><col style="width: 25%" /><col style="width: 67%" /></colgroup>
                    <thead>
                        <tr><th colspan="3" class="section-title">__SECTION__</th></tr>
                        <tr><th class="center">#</th><th>__ABBREVIATION__</th><th>__MEANING__</th></tr>
                    </thead>
                    <tbody>
                """
                .replace("__SECTION__", escape(language.text("3.1 Сокращения", "3.1 Қысқартулар", "3.1 Abbreviations")))
                .replace("__ABBREVIATION__", escape(language.text("Сокращение", "Қысқарту", "Abbreviation")))
                .replace("__MEANING__", escape(language.text("Расшифровка", "Мағынасы", "Meaning"))));
        var index = 1;
        for (var item : abbreviations) {
            html.append("<tr><td class=\"center\">").append(index++).append("</td><td>")
                    .append(escape(firstNonBlank(field(item, "shortForm"), field(item, "abbreviation"), field(item, "name"))))
                    .append("</td><td>")
                    .append(escape(firstNonBlank(field(item, "meaning"), field(item, "description"), field(item, "value"))))
                    .append("</td></tr>");
        }
        html.append("</tbody></table>");
    }

    private void appendSchedule(StringBuilder html, JsonNode content, ExportLanguage language) {
        var weeklyPlan = content.path("weeklyPlan");
        var detailedPlan = content.path("detailedPlan");

        if ((!weeklyPlan.isArray() || weeklyPlan.isEmpty()) && (!detailedPlan.isArray() || detailedPlan.isEmpty())) {
            return;
        }

        html.append("""
                <table class="syllabus-table schedule-table">
                    <colgroup>
                        <col style="width: 9%" />
                        <col style="width: 16%" />
                        <col style="width: 16%" />
                        <col style="width: 19%" />
                        <col style="width: 22%" />
                        <col style="width: 18%" />
                    </colgroup>
                    <thead>
                        <tr><th colspan="6" class="section-title">__SECTION__</th></tr>
                        <tr>
                            <th class="center">__WEEK__</th>
                            <th>__TOPIC__</th>
                            <th>__LECTURE__</th>
                            <th>__PRACTICE__</th>
                            <th>__INDEPENDENT__</th>
                            <th>__ASSESSMENT__</th>
                        </tr>
                    </thead>
                    <tbody>
                """
                .replace("__SECTION__", escape(language.text("3.2 Расписание дисциплины", "3.2 Пән кестесі", "3.2 Course Schedule")))
                .replace("__WEEK__", escape(language.text("Неделя", "Апта", "Week")))
                .replace("__TOPIC__", escape(language.text("Тема", "Тақырып", "Topic")))
                .replace("__LECTURE__", escape(language.text("Лекция / теория", "Дәріс / теория", "Lecture / Theory")))
                .replace("__PRACTICE__", escape(language.text("Практика / лабораторная", "Практика / зертхана", "Practice / Lab")))
                .replace("__INDEPENDENT__", escape(language.text("Самостоятельная работа", "Өзіндік жұмыс", "Independent work")))
                .replace("__ASSESSMENT__", escape(language.text("Оценивание / ресурсы", "Бағалау / ресурстар", "Assessment / Resources"))));

        var rowCount = Math.max(weeklyPlan.isArray() ? weeklyPlan.size() : 0, detailedPlan.isArray() ? detailedPlan.size() : 0);
        for (var index = 0; index < rowCount; index++) {
            var weeklyItem = weeklyPlan.path(index);
            var detailedItem = detailedPlan.path(index);
            html.append("<tr>")
                    .append("<td class=\"center\">").append(escape(firstNonBlank(
                            firstField(weeklyItem, "week"),
                            firstField(detailedItem, "week"),
                            String.valueOf(index + 1)
                    ))).append("</td>")
                    .append("<td>").append(renderMergedCell(weeklyItem, detailedItem, language, "topic", "module", "section", "title")).append("</td>")
                    .append("<td>").append(renderMergedCell(detailedItem, weeklyItem, language, "lectureTopics", "lecture", "theory", "description")).append("</td>")
                    .append("<td>").append(renderMergedCell(detailedItem, weeklyItem, language, "practiceTopics", "practice", "labTopics", "laboratory", "seminar")).append("</td>")
                    .append("<td>").append(renderMergedCell(detailedItem, weeklyItem, language, "iass", "sis", "independentWork", "homework")).append("</td>")
                    .append("<td>").append(renderMergedCell(detailedItem, weeklyItem, language, "assessment", "resources", "reading", "deliverables")).append("</td>")
                    .append("</tr>");
        }
        html.append("</tbody></table>");
    }

    private void appendCustomSections(StringBuilder html, JsonNode content, ExportLanguage language) {
        appendSectionCollection(html, language.text("Дополнительные разделы", "Қосымша бөлімдер", "Additional Sections"), content.path("optionalSections"), language);
        appendSectionCollection(html, language.text("Пользовательские разделы", "Пайдаланушы бөлімдері", "Custom Sections"), content.path("customSections"), language);
    }

    private void appendSectionCollection(StringBuilder html, String title, JsonNode sections, ExportLanguage language) {
        if (!sections.isArray() || sections.isEmpty()) {
            return;
        }
        html.append("<table class=\"syllabus-table section-collection\"><thead><tr><th colspan=\"2\" class=\"section-title\">")
                .append(escape(title))
                .append("</th></tr></thead><tbody>");
        for (var section : sections) {
            appendRowHtml(
                    html,
                    escape(firstNonBlank(field(section, "title"), field(section, "name"), language.text("Раздел", "Бөлім", "Section"))),
                    renderSectionContent(section, language)
            );
        }
        html.append("</tbody></table>");
    }

    private String workloadTable(JsonNode workload, JsonNode creditsNode, ExportLanguage language) {
        return """
                <table class="nested">
                    <tr>
                        <th rowspan="2">__ECTS__</th>
                        <th colspan="3">__CONTACT__</th>
                        <th rowspan="2">IASS</th>
                        <th rowspan="2">SIS</th>
                        <th rowspan="2">__TOTAL__</th>
                    </tr>
                    <tr>
                        <th>__LECTURES__</th>
                        <th>__PRACTICE__</th>
                        <th>__LAB__</th>
                    </tr>
                    <tr>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                        <td class="center">%s</td>
                    </tr>
                </table>
                """
                .replace("__ECTS__", language.text("Кредиты<br />ECTS", "ECTS<br />кредиттері", "ECTS<br />credits"))
                .replace("__CONTACT__", language.text("Контактные часы", "Байланыс сағаттары", "Contact hours"))
                .replace("__TOTAL__", language.text("Всего часов", "Жалпы сағат", "Total hours"))
                .replace("__LECTURES__", language.text("Лекции", "Дәрістер", "Lectures"))
                .replace("__PRACTICE__", language.text("Практические<br />занятия", "Практикалық<br />сабақтар", "Practice<br />sessions"))
                .replace("__LAB__", language.text("Лабораторные<br />работы", "Зертханалық<br />жұмыстар", "Laboratory<br />work"))
                .formatted(
                escape(numberText(creditsNode, "0")),
                escape(numberText(workload.path("lecturesHours"), "0")),
                escape(numberText(workload.path("practiceHours"), "0")),
                escape(numberText(workload.path("labHours"), "0")),
                escape(numberText(workload.path("iassHours"), "0")),
                escape(numberText(workload.path("sisHours"), "0")),
                escape(numberText(workload.path("totalHours"), "0"))
        );
    }

    private String renderGradingSchema(JsonNode content, ExportLanguage language) {
        var gradingSchema = content.path("gradingSchema");
        if (!gradingSchema.isArray() || gradingSchema.isEmpty()) {
            return renderText(language.text(
                    "Правила оценивания и задания опубликованы в Moodle.",
                    "Бағалау ережелері мен тапсырмалар Moodle жүйесінде жарияланған.",
                    "See the assessment rules and assignments published in Moodle."
            ), language);
        }

        var structured = false;
        for (var item : gradingSchema) {
            if (item.isObject()) {
                structured = true;
                break;
            }
        }
        if (!structured) {
            return renderList(gradingSchema, language.notProvided(), language);
        }

        if (GradingScheme.usesPoints(content)) return renderPointsScheme(content, language);

        var html = new StringBuilder("""
                <table class="nested">
                    <colgroup><col style="width: 8%" /><col style="width: 32%" /><col style="width: 14%" /><col style="width: 46%" /></colgroup>
                    <tr><th>#</th><th>__ASSESSMENT__</th><th>__WEIGHT__</th><th>__DESCRIPTION__</th></tr>
                """
                .replace("__ASSESSMENT__", escape(language.text("Оценивание", "Бағалау", "Assessment")))
                .replace("__WEIGHT__", escape(language.text("Вес", "Үлес", "Weight")))
                .replace("__DESCRIPTION__", escape(language.text("Описание", "Сипаттама", "Description"))));
        var index = 1;
        for (var item : gradingSchema) {
            html.append("<tr><td class=\"center\">").append(index++).append("</td><td>")
                    .append(escape(firstNonBlank(field(item, "name"), field(item, "title"), language.text("Оценивание", "Бағалау", "Assessment"))))
                    .append("</td><td class=\"center\">")
                    .append(escape(weight(item.path("weight"))))
                    .append("</td><td>")
                    .append(renderText(firstNonBlank(field(item, "description"), field(item, "notes"), ""), language))
                    .append("</td></tr>");
        }
        html.append("</table>");
        var manualFormula = localizedText(content, language, "assessmentFormula", "");
        if (!manualFormula.isBlank()) html.append(renderText(manualFormula, language));
        return html.toString();
    }

    private String renderPointsScheme(JsonNode content, ExportLanguage language) {
        var pointsLabel = language.text("Баллы", "Балл", "Points");
        var html = new StringBuilder("""
                <table class="nested">
                    <colgroup><col style="width: 23%" /><col style="width: 43%" /><col style="width: 12%" /><col style="width: 22%" /></colgroup>
                    <tr><th>
                """)
                .append(language.text("Период", "Кезең", "Period")).append("</th><th>")
                .append(language.text("Задание", "Тапсырма", "Assignment")).append("</th><th>")
                .append(pointsLabel).append("</th><th>")
                .append(language.text("Форма оценивания", "Бағалау формасы", "Form of assessment")).append("</th></tr>");
        var items = content.path("gradingSchema");
        for (var item : items) {
            var assignment = firstNonBlank(field(item, "name"), field(item, "title"), language.notProvided());
            var week = field(item, "dueWeek");
            var description = field(item, "description");
            html.append("<tr><td>").append(escape(gradingStage(field(item, "attestationStage"), language)))
                    .append("</td><td>").append(escape(assignment));
            if (!week.isBlank()) html.append(" (").append(escape(week)).append(")");
            if (!description.isBlank()) html.append("<br />").append(escape(description));
            html.append("</td><td class=\"center\">").append(GradingScheme.decimal(GradingScheme.points(item)))
                    .append("</td><td>").append(escape(field(item, "assessmentType"))).append("</td></tr>");
        }
        for (var total : GradingScheme.stageTotals(items).entrySet()) {
            html.append("<tr><td colspan=\"2\"><strong>").append(escape(gradingStage(total.getKey(), language))).append(" · ")
                    .append(language.text("Итого", "Барлығы", "Total")).append("</strong></td><td class=\"center\">")
                    .append(GradingScheme.decimal(total.getValue())).append("</td><td></td></tr>");
        }
        html.append("</table>");
        var terms = GradingScheme.terms(content);
        if (!terms.isEmpty()) {
            var formula = terms.stream().map(term -> GradingScheme.decimal(term.weight()) + " × ("
                    + (term.source().equals("stage") ? gradingStage(term.label(), language) : term.label())
                    + " / " + GradingScheme.decimal(term.maxPoints()) + ")")
                    .collect(java.util.stream.Collectors.joining(" + "));
            html.append(renderText(language.text("Итоговая оценка (%)", "Қорытынды баға (%)", "Final grade (%)")
                    + " = 100 × (" + formula + ")", language));
        } else {
            var manualFormula = localizedText(content, language, "assessmentFormula", "");
            if (!manualFormula.isBlank()) html.append(renderText(manualFormula, language));
        }
        return html.toString();
    }

    private String gradingStage(String stage, ExportLanguage language) {
        return switch (stage) {
            case "Continuous assessment" -> language.text("Текущий контроль", "Ағымдық бақылау", stage);
            case "First attestation" -> language.text("Первая аттестация", "Бірінші аттестаттау", stage);
            case "Second attestation" -> language.text("Вторая аттестация", "Екінші аттестаттау", stage);
            case "Final assessment" -> language.text("Итоговая аттестация", "Қорытынды аттестаттау", stage);
            default -> stage;
        };
    }

    private String renderResources(JsonNode resources, ExportLanguage language) {
        if (!resources.isArray() || resources.isEmpty()) {
            return renderText(language.text(
                    "Учебные ресурсы предоставляются преподавателем через Moodle и библиотеку университета.",
                    "Оқу ресурстарын оқытушы Moodle және университет кітапханасы арқылы ұсынады.",
                    "Learning resources are provided by the instructor through Moodle and the university library."
            ), language);
        }

        var html = new StringBuilder("""
                <table class="nested">
                    <colgroup><col style="width: 7%" /><col style="width: 39%" /><col style="width: 24%" /><col style="width: 10%" /><col style="width: 20%" /></colgroup>
                    <tr>
                        <th>#</th>
                        <th>__TITLE__</th>
                        <th>__AUTHOR__</th>
                        <th>__YEAR__</th>
                        <th>__TYPE__</th>
                    </tr>
                """
                .replace("__TITLE__", escape(language.text("Название", "Атауы", "Title")))
                .replace("__AUTHOR__", escape(language.text("Автор", "Автор", "Author")))
                .replace("__YEAR__", escape(language.text("Год", "Жыл", "Year")))
                .replace("__TYPE__", escape(language.text("Тип", "Түрі", "Type"))));
        var index = 1;
        for (var item : resources) {
            html.append("<tr><td class=\"center\">").append(index++).append("</td><td>")
                    .append(resourceTitle(item, language))
                    .append("</td><td>")
                    .append(escape(field(item, "author")))
                    .append("</td><td class=\"center\">")
                    .append(escape(firstNonBlank(field(item, "year"), field(item, "publicationYear"))))
                    .append("</td><td>")
                    .append(escape(firstNonBlank(field(item, "type"), item.path("isRequired").asBoolean(false)
                            ? language.text("Основной", "Негізгі", "Main")
                            : language.text("Дополнительный", "Қосымша", "Additional"))))
                    .append("</td></tr>");
        }
        html.append("</table>");
        return html.toString();
    }

    private String renderCoursePolicies(JsonNode content, ExportLanguage language) {
        var policies = localizedNode(content, language, "coursePolicies");
        var rows = new ArrayList<String>();
        addPolicy(rows, language.text("Посещаемость", "Қатысу", "Attendance"), firstNonBlank(field(policies, "attendance"), defaultAttendancePolicy(language)));
        addPolicy(rows, language.text("Поздняя сдача", "Кеш тапсыру", "Late submissions"), firstNonBlank(field(policies, "lateSubmissions"), defaultLateSubmissionPolicy(language)));
        addPolicy(rows, language.text("Аттестации I и II", "I және II аттестаттау", "Attestation I and II"), firstNonBlank(field(policies, "examsAttestation"), defaultExamPolicy(language)));
        addPolicy(rows, language.text("Поведение на занятиях", "Сабақтағы тәртіп", "Classroom behavior"), firstNonBlank(field(policies, "classroomBehavior"), defaultClassroomPolicy(language)));
        addPolicy(rows, language.text("Коммуникация", "Байланыс", "Communication"), firstNonBlank(
                field(policies, "communicationPolicy"),
                language.text(
                        "Студентам рекомендуется обращаться к преподавателю по электронной почте или в часы консультаций.",
                        "Студенттерге оқытушымен электрондық пошта немесе кеңес беру сағаттары арқылы байланысу ұсынылады.",
                        "Students are encouraged to contact the instructor by email or during office hours."
                )
        ));
        addPolicy(rows, language.text("Другие правила", "Басқа ережелер", "Other policies"), field(policies, "otherPolicies"));
        return String.join("", rows);
    }

    private void addPolicy(List<String> rows, String title, String value) {
        var normalized = normalized(value);
        if (normalized != null) {
            rows.add("<p><strong>" + escape(title) + ":</strong> " + inlineText(normalized) + "</p>");
        }
    }

    private String renderList(JsonNode arrayNode, String fallback, ExportLanguage language) {
        if (!arrayNode.isArray() || arrayNode.isEmpty()) {
            return renderText(fallback, language);
        }
        var rows = new ArrayList<String>();
        for (var item : arrayNode) {
            var text = normalized(itemText(item));
            if (text != null) {
                rows.add("<li>" + inlineText(text) + "</li>");
            }
        }
        return rows.isEmpty() ? renderText(fallback, language) : "<ul>" + String.join("", rows) + "</ul>";
    }

    private String renderText(String value, ExportLanguage language) {
        var normalized = normalized(stripHtml(value));
        if (normalized == null) {
            return "<p>" + escape(language.notProvided()) + "</p>";
        }
        var paragraphs = new ArrayList<String>();
        for (var line : normalized.split("\\R+")) {
            var item = normalized(line);
            if (item != null) {
                paragraphs.add("<p>" + inlineText(item) + "</p>");
            }
        }
        return paragraphs.isEmpty() ? "<p>" + escape(language.notProvided()) + "</p>" : String.join("", paragraphs);
    }

    private String renderMergedCell(JsonNode primary, JsonNode secondary, ExportLanguage language, String... fields) {
        return renderText(firstNonBlank(firstField(primary, fields), firstField(secondary, fields)), language);
    }

    private String renderSectionContent(JsonNode section, ExportLanguage language) {
        if (!section.isObject()) {
            return renderText(itemText(section), language);
        }
        var items = section.path("items");
        if (items.isArray() && !items.isEmpty()) {
            return renderList(items, language.notProvided(), language);
        }

        var content = section.path("content");
        if (content.isObject()) {
            return switch (field(content, "kind")) {
                case "richText" -> renderText(field(content, "html"), language);
                case "links" -> renderLinks(content.path("items"), language);
                case "table" -> renderAdditionalTable(content, language);
                case "list" -> renderList(content.path("items"), language.notProvided(), language);
                case "structured" -> renderStructuredContent(content, language);
                default -> renderText(itemText(content), language);
            };
        }
        return renderText(firstNonBlank(
                field(section, "content"),
                field(section, "description"),
                field(section, "text"),
                field(section, "value")
        ), language);
    }

    private String renderLinks(JsonNode links, ExportLanguage language) {
        if (!links.isArray() || links.isEmpty()) {
            return renderText(language.notProvided(), language);
        }
        var rows = new ArrayList<String>();
        for (var link : links) {
            var label = firstNonBlank(field(link, "label"), field(link, "title"), field(link, "name"));
            var url = firstNonBlank(field(link, "url"), field(link, "href"));
            var value = joinNonBlank(label, url);
            if (normalized(value) != null) {
                rows.add("<li>" + inlineText(value) + "</li>");
            }
        }
        return rows.isEmpty() ? renderText(language.notProvided(), language) : "<ul>" + String.join("", rows) + "</ul>";
    }

    private String renderAdditionalTable(JsonNode content, ExportLanguage language) {
        var rows = content.path("rows");
        if (!rows.isArray() || rows.isEmpty()) {
            return renderText(language.notProvided(), language);
        }

        var headers = content.path("columns");
        if (!headers.isArray() || headers.isEmpty()) {
            headers = content.path("headers");
        }

        var html = new StringBuilder("<table class=\"nested\">");
        if (headers.isArray() && !headers.isEmpty()) {
            html.append("<tr>");
            for (var header : headers) {
                html.append("<th>").append(escape(firstNonBlank(
                        itemText(header),
                        field(header, "label"),
                        field(header, "key")
                ))).append("</th>");
            }
            html.append("</tr>");
        }
        for (var row : rows) {
            if (!row.isArray()) {
                continue;
            }
            html.append("<tr>");
            for (var cell : row) {
                html.append("<td>").append(renderText(itemText(cell), language)).append("</td>");
            }
            html.append("</tr>");
        }
        return html.append("</table>").toString();
    }

    private String renderStructuredContent(JsonNode content, ExportLanguage language) {
        var html = new StringBuilder();
        var intro = normalized(field(content, "intro"));
        if (intro != null) {
            html.append(renderText(intro, language));
        }
        var blocks = content.path("blocks");
        if (blocks.isArray()) {
            for (var block : blocks) {
                var heading = normalized(field(block, "heading"));
                var body = normalized(field(block, "body"));
                if (heading != null) {
                    html.append("<p><strong>").append(escape(heading)).append("</strong></p>");
                }
                if (body != null) {
                    html.append(renderText(body, language));
                }
            }
        }
        return html.isEmpty() ? renderText(language.notProvided(), language) : html.toString();
    }

    private String resourceTitle(JsonNode item, ExportLanguage language) {
        var title = firstNonBlank(field(item, "title"), field(item, "name"), language.notProvided());
        var details = new ArrayList<String>();
        addIfPresent(details, "ISBN", field(item, "isbn"));
        addIfPresent(details, language.text("Издательство", "Баспасы", "Publisher"), field(item, "publisher"));
        addIfPresent(details, "URL", field(item, "url"));
        addIfPresent(details, language.text("Примечания", "Ескертпелер", "Notes"), field(item, "notes"));
        if (details.isEmpty()) {
            return escape(title);
        }
        return escape(title) + "<br /><span class=\"small muted\">" + escape(String.join("; ", details)) + "</span>";
    }

    private void appendRow(StringBuilder html, String label, String value, ExportLanguage language) {
        appendRowHtml(html, label, renderText(value, language));
    }

    private void appendRowHtml(StringBuilder html, String label, String valueHtml) {
        html.append("<tr><td>")
                .append(label)
                .append("</td><td>")
                .append(valueHtml)
                .append("</td></tr>");
    }

    private void appendNumberedRow(StringBuilder html, String number, String label, String valueHtml) {
        html.append("<tr><td><table class=\"nested\"><tr><td class=\"center\" style=\"width:24px;border:0;\">")
                .append(escape(number))
                .append("</td><td style=\"border:0;\">")
                .append(label)
                .append("</td></tr></table></td><td>")
                .append(valueHtml)
                .append("</td></tr>");
    }

    private String directorDisplayName(SyllabusResponse syllabus, JsonNode content) {
        var nameFromContent = firstNonBlank(
                text(content, "directorFullName", ""),
                text(content, "directorName", ""),
                text(content, "approvedBy", "")
        );
        var signature = directoryService.getStaffSignatureName(syllabus.directorUsername(), nameFromContent);
        if (signature != null || !"Draft".equalsIgnoreCase(syllabus.status()) || syllabus.sectionPolicy() == null) {
            return signature;
        }
        // For a draft, the school's current verified dean can fill a missing approval label.
        return directoryService.getSchoolDeanSignatureName(syllabus.sectionPolicy().schoolId());
    }

    private String approvalRole(String directorName, ExportLanguage language) {
        var director = normalized(directorName);
        return director == null
                ? language.text("Декан школы", "Мектеп деканы", "Dean of School")
                : language.text("Декан школы: ", "Мектеп деканы: ", "Dean of School: ") + director;
    }

    private String degreeAndProgram(JsonNode content, ExportLanguage language) {
        return firstNonBlank(
                joinNonBlank(
                        directoryValue(text(content, "degreeLevel", ""), language),
                        text(content, "program", ""),
                        localizedText(content, language, "curriculumRelation", "")
                ),
                text(content, "degreeCycle", ""),
                text(content, "program", "")
        );
    }

    private String yearAndTrimester(JsonNode content, ExportLanguage language) {
        return joinNonBlank(
                firstNonBlank(text(content, "year", ""), text(content, "courseYear", "")),
                directoryValue(text(content, "trimester", ""), language)
        );
    }

    private String instructors(JsonNode instructors, String fallbackEmail) {
        if (!instructors.isArray() || instructors.isEmpty()) {
            return fallbackEmail;
        }
        var rows = new ArrayList<String>();
        for (var instructor : instructors) {
            var name = firstNonBlank(field(instructor, "fullName"), field(instructor, "name"), "");
            var position = field(instructor, "position");
            var email = field(instructor, "email");
            var office = firstNonBlank(field(instructor, "officeOrContact"), field(instructor, "cabinet"), field(instructor, "workplace"));
            var parts = new ArrayList<String>();
            addIfPresent(parts, null, name);
            addIfPresent(parts, null, position);
            addIfPresent(parts, null, email);
            addIfPresent(parts, null, office);
            if (!parts.isEmpty()) {
                rows.add(String.join(", ", parts));
            }
        }
        return rows.isEmpty() ? fallbackEmail : String.join("\n", rows);
    }

    private String firstField(JsonNode item, String... fields) {
        for (var field : fields) {
            var value = field(item, field);
            if (normalized(value) != null) {
                return value;
            }
        }
        return "";
    }

    private String itemText(JsonNode item) {
        if (item == null || item.isMissingNode() || item.isNull()) {
            return "";
        }
        if (item.isTextual() || item.isNumber() || item.isBoolean()) {
            return item.asText("");
        }
        if (item.isObject()) {
            return firstNonBlank(
                    field(item, "text"),
                    field(item, "value"),
                    field(item, "description"),
                    field(item, "name"),
                    field(item, "title"),
                    field(item, "topic"),
                    field(item, "lectureTopics")
            );
        }
        return "";
    }

    private String text(JsonNode node, String field, String fallback) {
        return firstNonBlank(field(node, field), fallback);
    }

    private JsonNode localizedNode(JsonNode content, ExportLanguage language, String field) {
        var translations = content.path("translations");
        var translation = translations.path(language.code);
        if (translation.isObject() && translation.has(field) && !translation.path(field).isNull()) {
            return translation.path(field);
        }
        return content.path(field);
    }

    private String localizedText(JsonNode content, ExportLanguage language, String field, String fallback) {
        return firstNonBlank(itemText(localizedNode(content, language, field)), fallback);
    }

    private String directoryValue(String value, ExportLanguage language) {
        var normalized = normalized(value);
        if (normalized == null) {
            return "";
        }
        return switch (normalized.toLowerCase(Locale.ROOT)) {
            case "bachelor" -> language.text("Бакалавриат", "Бакалавриат", "Bachelor");
            case "master" -> language.text("Магистратура", "Магистратура", "Master");
            case "phd" -> language.text("Докторантура PhD", "PhD докторантурасы", "PhD");
            case "english" -> language.text("Английский", "Ағылшын тілі", "English");
            case "russian" -> language.text("Русский", "Орыс тілі", "Russian");
            case "kazakh" -> language.text("Казахский", "Қазақ тілі", "Kazakh");
            case "autumn" -> language.text("Осенний триместр", "Күзгі триместр", "Autumn trimester");
            case "spring" -> language.text("Весенний триместр", "Көктемгі триместр", "Spring trimester");
            case "summer" -> language.text("Летний триместр", "Жазғы триместр", "Summer trimester");
            default -> {
                var term = normalized.toLowerCase(Locale.ROOT).matches("term\\s+\\d+")
                        ? normalized.replaceFirst("(?i)term\\s+", "")
                        : null;
                yield term == null
                        ? normalized
                        : language.text("Триместр " + term, term + "-триместр", "Term " + term);
            }
        };
    }

    private String field(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.has(field)) {
            return "";
        }
        var value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return "";
        }
        return value.isTextual() || value.isNumber() || value.isBoolean() ? value.asText("") : itemText(value);
    }

    private String numberText(JsonNode node, String fallback) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return fallback;
        }
        if (node.isNumber()) {
            return node.numberValue().toString();
        }
        var value = normalized(node.asText(""));
        return value == null ? fallback : value;
    }

    private String weight(JsonNode node) {
        var value = numberText(node, "");
        if (value.isBlank()) {
            return "";
        }
        return value.endsWith("%") ? value : value + "%";
    }

    private String joinNonBlank(String... values) {
        var result = new ArrayList<String>();
        for (var value : values) {
            var normalized = normalized(value);
            if (normalized != null) {
                result.add(normalized);
            }
        }
        return String.join("; ", result);
    }

    private String firstNonBlank(String... values) {
        for (var value : values) {
            var normalized = normalized(value);
            if (normalized != null) {
                return normalized;
            }
        }
        return "";
    }

    private String normalized(String value) {
        var result = Objects.toString(value, "").trim();
        return result.isBlank() ? null : result;
    }

    private String stripHtml(String value) {
        return Objects.toString(value, "")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", "")
                .trim();
    }

    private String inlineText(String value) {
        return escape(value).replace("\n", "<br />");
    }

    private String escape(String value) {
        return value == null ? "" : new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private void addIfPresent(List<String> values, String label, String value) {
        var normalized = normalized(value);
        if (normalized != null) {
            values.add(label == null ? normalized : label + ": " + normalized);
        }
    }

    private String defaultTeachingMethods(ExportLanguage language) {
        return language.text(
                "Лекции, практические занятия, групповые обсуждения, самостоятельная работа и проектное обучение.",
                "Дәрістер, практикалық сабақтар, топтық талқылаулар, өзіндік жұмыс және жобалық оқыту.",
                "Lectures, practical sessions, group discussions, independent work and project-based learning."
        );
    }

    private String defaultAcademicIntegrity(ExportLanguage language) {
        return language.text(
                "Соблюдайте Правила академической честности, утвержденные Ученым советом ТОО «Astana IT University». Задания и экзамены выполняются самостоятельно; источники должны быть корректно указаны; плагиат и несанкционированная помощь запрещены.",
                "«Astana IT University» ЖШС Ғылыми кеңесі бекіткен Академиялық адалдық қағидаларын сақтаңыз. Тапсырмалар мен емтихандар өз бетінше орындалады; дереккөздер дұрыс көрсетілуі тиіс; плагиат пен рұқсат етілмеген көмекке тыйым салынады.",
                "Follow the Rules of Academic Integrity approved by the Scientific Council of LLP \"Astana IT University\". Students must complete assignments and exams independently, properly cite sources, and avoid plagiarism or unauthorized assistance."
        );
    }

    private String defaultAttendancePolicy(ExportLanguage language) {
        return language.text(
                "Посещение занятий обязательно. Для допуска к итоговому экзамену обычно требуется не менее 70% посещаемости.",
                "Сабаққа қатысу міндетті. Қорытынды емтиханға жіберілу үшін әдетте кемінде 70% қатысу талап етіледі.",
                "Attendance is compulsory. Students are normally required to achieve at least 70% attendance to be admitted to the final examination."
        );
    }

    private String defaultLateSubmissionPolicy(ExportLanguage language) {
        return language.text(
                "Задания должны быть сданы в установленный срок. За позднюю сдачу могут применяться штрафы согласно правилам дисциплины и университета.",
                "Тапсырмалар белгіленген мерзімде тапсырылуы тиіс. Кеш тапсырылған жұмыстарға пән және университет ережелеріне сәйкес айыппұл қолданылуы мүмкін.",
                "Assignments are expected to be submitted on time. Late submissions may be penalized according to course and university policies."
        );
    }

    private String defaultExamPolicy(ExportLanguage language) {
        return language.text(
                "Студенты, не набравшие минимальный балл за аттестационные периоды, могут не освоить дисциплину согласно правилам университета.",
                "Аттестаттау кезеңдерінде ең төменгі балл жинамаған студенттер университет ережелеріне сәйкес пәнді меңгермеген болып есептелуі мүмкін.",
                "Students who score less than the minimum threshold for attestation periods may fail the course according to university regulations."
        );
    }

    private String defaultClassroomPolicy(ExportLanguage language) {
        return language.text(
                "Студенты должны уважительно участвовать в занятиях, не нарушать учебный процесс и использовать ноутбуки или мобильные устройства только в учебных целях.",
                "Студенттер сабаққа құрметпен қатысып, оқу үдерісіне кедергі келтірмеуі және ноутбуктер мен мобильді құрылғыларды тек оқу мақсатында пайдалануы тиіс.",
                "Students must participate respectfully, avoid disrupting classes, and use laptops or mobile devices only for classroom purposes."
        );
    }

    private String defaultInclusionStatements(ExportLanguage language) {
        return language.text(
                "Студенты должны активно слушать, уважать других, участвовать в меру своих возможностей и поддерживать инклюзивную образовательную среду.",
                "Студенттер белсенді тыңдап, өзгелерді құрметтеп, өз мүмкіндігінше қатысып, инклюзивті білім беру ортасын қолдауы тиіс.",
                "Students are expected to listen actively, respect others, participate to the fullest of their ability, and support an inclusive learning environment."
        );
    }

    private enum ExportLanguage {
        RU("ru"),
        KK("kk"),
        EN("en");

        private final String code;

        ExportLanguage(String code) {
            this.code = code;
        }

        private String text(String ru, String kk, String en) {
            return switch (this) {
                case RU -> ru;
                case KK -> kk;
                case EN -> en;
            };
        }

        private String notProvided() {
            return text("Не указано.", "Көрсетілмеген.", "Not provided.");
        }

        private static ExportLanguage from(String value) {
            return switch (Objects.toString(value, "en").trim().toLowerCase(Locale.ROOT)) {
                case "ru" -> RU;
                case "kk", "kz" -> KK;
                case "en", "" -> EN;
                default -> throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "language must be one of: ru, kk, en"
                );
            };
        }
    }

    private void registerFonts(PdfRendererBuilder builder) {
        registerFont(builder, "DejaVu Serif",
                "C:\\Windows\\Fonts\\times.ttf",
                "C:\\Windows\\Fonts\\DejaVuSerif.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf",
                "/usr/share/fonts/dejavu/DejaVuSerif.ttf",
                "/System/Library/Fonts/Supplemental/Times New Roman.ttf",
                "/Library/Fonts/Times New Roman.ttf"
        );
        registerFont(builder, "DejaVu Sans",
                "C:\\Windows\\Fonts\\arial.ttf",
                "C:\\Windows\\Fonts\\DejaVuSans.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                "/usr/share/fonts/dejavu/DejaVuSans.ttf",
                "/System/Library/Fonts/Supplemental/Arial.ttf",
                "/Library/Fonts/Arial.ttf"
        );
    }

    private void registerFont(PdfRendererBuilder builder, String family, String... candidates) {
        for (var candidate : candidates) {
            var path = Path.of(candidate);
            if (Files.isRegularFile(path)) {
                builder.useFont(new File(candidate), family);
                return;
            }
        }
    }

    private static String loadOfficialLogo() {
        try (var input = SyllabusPdfExportService.class.getResourceAsStream("/pdf/aitu-logo.svg")) {
            if (input == null) {
                throw new IllegalStateException("Official AITU logo resource is missing");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load official AITU logo resource", exception);
        }
    }
}
