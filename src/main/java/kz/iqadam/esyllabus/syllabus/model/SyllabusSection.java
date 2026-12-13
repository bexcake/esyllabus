package kz.iqadam.esyllabus.syllabus.model;

import java.util.List;

/** Stable section keys shared by validation and the settings API. */
public record SyllabusSection(String key, String title, List<String> fields) {
    public static final List<SyllabusSection> ALL = List.of(
            new SyllabusSection("core-info", "Basic course information", List.of("title", "code", "degreeLevel", "program", "school", "academicYear", "trimester", "languageOfInstruction")),
            new SyllabusSection("instructors", "Instructors", List.of("instructors")),
            new SyllabusSection("credits-workload", "Credits and workload", List.of("credits", "workload")),
            new SyllabusSection("prerequisites-postrequisites", "Prerequisites and postrequisites", List.of("prerequisites", "postrequisites")),
            new SyllabusSection("overview", "Course overview", List.of("overview")),
            new SyllabusSection("goals", "Course goals", List.of("goals")),
            new SyllabusSection("learning-outcomes", "Learning outcomes", List.of("learningOutcomes")),
            new SyllabusSection("teaching-methods", "Teaching methods", List.of("teachingMethods")),
            new SyllabusSection("grading-schema", "Grading schema", List.of("gradingSchema", "gradingFormula", "assessmentFormula", "finalAssessmentForm", "examRequirements")),
            new SyllabusSection("academic-integrity", "Academic integrity", List.of("academicIntegrity")),
            new SyllabusSection("course-policies", "Course policies", List.of("coursePolicies")),
            new SyllabusSection("inclusion-statements", "Inclusion statements", List.of("inclusionStatements")),
            new SyllabusSection("technology-employed", "Technology employed", List.of("technologyEmployed")),
            new SyllabusSection("resources", "Resources", List.of("resources")),
            new SyllabusSection("abbreviations", "Abbreviations", List.of("abbreviations")),
            new SyllabusSection("weekly-plan", "Weekly plan", List.of("weeklyPlan")),
            new SyllabusSection("detailed-plan", "Detailed plan", List.of("detailedPlan"))
    );
}
