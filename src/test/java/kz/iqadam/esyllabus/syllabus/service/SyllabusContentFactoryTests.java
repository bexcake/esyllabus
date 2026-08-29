package kz.iqadam.esyllabus.syllabus.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SyllabusContentFactoryTests {

    @Test
    void parseInstructorsPreservesOrderAndRemovesDuplicates() {
        var instructors = SyllabusContentFactory.parseInstructors(
                " Teacher One |Teacher One| Teacher Two | |Teacher Two"
        );

        assertThat(instructors).containsExactly("Teacher One", "Teacher Two");
    }
}
