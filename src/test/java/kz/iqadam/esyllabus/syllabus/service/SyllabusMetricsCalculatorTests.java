package kz.iqadam.esyllabus.syllabus.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SyllabusMetricsCalculatorTests {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SyllabusContentFactory contentFactory = new SyllabusContentFactory(objectMapper);
    private final SyllabusMetricsCalculator calculator = new SyllabusMetricsCalculator();

    @Test
    void blankSyllabusHasLowCompletion() {
        var blank = contentFactory.createBlank();
        var metrics = calculator.calculate(blank);

        assertThat(metrics.sectionsTotal()).isEqualTo(17);
        assertThat(metrics.sectionsCompleted()).isEqualTo(0);
        assertThat(metrics.progress()).isEqualTo(0);
    }

    @Test
    void completeSyllabusGetsFullProgress() {
        var content = completeSyllabus();

        var metrics = calculator.calculate(content);
        assertThat(metrics.sectionsCompleted()).isEqualTo(17);
        assertThat(metrics.sectionsTotal()).isEqualTo(17);
        assertThat(metrics.progress()).isEqualTo(100);
        assertThat(metrics.readyForReview()).isTrue();
    }

    @Test
    void hiddenAdditionalSectionDoesNotBlockReview() {
        var content = completeSyllabus();
        content.withArray("customSections").add(objectMapper.createObjectNode()
                .put("id", "hidden-notes")
                .put("title", "")
                .put("visible", false));

        var metrics = calculator.calculate(content);

        assertThat(metrics.sectionsCompleted()).isEqualTo(18);
        assertThat(metrics.sectionsTotal()).isEqualTo(18);
        assertThat(metrics.readyForReview()).isTrue();
    }

    @Test
    void incompleteInstructorAndInvalidGradingPointsAreReported() {
        var content = completeSyllabus();
        content.withArray("instructors").add(objectMapper.createObjectNode());
        ((ObjectNode) content.withArray("gradingSchema").get(0)).put("weight", 0);

        var metrics = calculator.calculate(content);

        assertThat(metrics.readyForReview()).isFalse();
        assertThat(metrics.missingSections())
                .extracting(SyllabusMetrics.MissingSection::key)
                .containsExactlyInAnyOrder("instructors", "grading-schema");
    }

    @Test
    void acceptsIndependentStagePointsAndNormalizesRelativeFinalWeights() {
        var content = completeSyllabus();
        var schema = content.withArray("gradingSchema").removeAll();
        schema.addObject().put("id", "assignment-1").put("name", "Assignment 1")
                .put("attestationStage", "First attestation").put("maxPoints", 80);
        schema.addObject().put("id", "midterm").put("name", "Midterm")
                .put("attestationStage", "First attestation").put("maxPoints", 20);
        schema.addObject().put("id", "endterm").put("name", "Endterm")
                .put("attestationStage", "Second attestation").put("maxPoints", 65.5);
        schema.addObject().put("id", "exam").put("name", "Final exam")
                .put("attestationStage", "Final assessment").put("maxPoints", 100);
        var formula = content.withArray("gradingFormula");
        formula.addObject().put("source", "stage").put("key", "First attestation").put("weight", 3);
        formula.addObject().put("source", "stage").put("key", "Second attestation").put("weight", 3);
        formula.addObject().put("source", "item").put("key", "exam").put("weight", 4);

        assertThat(calculator.calculate(content).readyForReview()).isTrue();
        var terms = GradingScheme.terms(content);
        assertThat(terms).extracting(term -> GradingScheme.decimal(term.maxPoints())).containsExactly("100", "65.5", "100");
        assertThat(terms).extracting(term -> GradingScheme.decimal(term.weight())).containsExactly("0.3", "0.3", "0.4");

        schema.remove(3);
        assertThat(calculator.calculate(content).readyForReview()).isFalse();
    }

    private ObjectNode completeSyllabus() {
        var content = contentFactory.createBlank();
        content.put("title", "Test");
        content.put("code", "C-1");
        content.put("degreeLevel", "Bachelor");
        content.put("program", "CS");
        content.put("academicYear", "2026-2027");
        content.put("trimester", "Spring");
        content.put("languageOfInstruction", "English");
        content.put("credits", 5);
        content.put("prerequisites", "none");
        content.put("postrequisites", "next course");
        content.put("overview", "Overview");
        content.put("academicIntegrity", "Integrity");
        content.put("inclusionStatements", "Inclusion");

        var workload = content.with("workload");
        workload.put("lecturesHours", 30);
        workload.put("practiceHours", 15);
        workload.put("labHours", 0);
        workload.put("iassHours", 15);
        workload.put("sisHours", 90);
        workload.put("totalHours", 150);

        content.withArray("instructors").add(objectMapper.createObjectNode().put("fullName", "Teacher"));
        content.withArray("goals").add("Goal");
        content.withArray("learningOutcomes").add("Outcome");
        content.withArray("teachingMethods").add("Method");
        content.withArray("technologyEmployed").add("Moodle");
        content.withArray("gradingSchema").add(objectMapper.createObjectNode().put("name", "Exam").put("weight", 100));
        content.withArray("resources").add(objectMapper.createObjectNode().put("title", "Book"));
        content.withArray("abbreviations").add(objectMapper.createObjectNode().put("shortForm", "LMS").put("meaning", "Learning Management System"));
        content.withArray("weeklyPlan").add(objectMapper.createObjectNode().put("topic", "Week topic"));
        content.withArray("detailedPlan").add(objectMapper.createObjectNode().put("lectureTopics", "Lecture topic"));

        var policies = content.with("coursePolicies");
        policies.put("attendance", "Required");
        policies.put("lateSubmissions", "Allowed with penalty");
        policies.put("examsAttestation", "Midterm");
        policies.put("classroomBehavior", "Respect");
        policies.put("communicationPolicy", "Email");
        policies.put("otherPolicies", "None");
        return content;
    }
}
