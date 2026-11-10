package kz.iqadam.esyllabus.integration.megapro;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MegaProMarcRecordParserTest {
    @Test
    void readsFieldLayoutObservedInBooksDatabaseWithoutInventingLanguageOrDiscipline() {
        // Reconstructed bibliographic fields observed through SSMS, not a full source export.
        var item = String.join("\u001e",
                "000 \u001f000697nam  2200217   4500",
                "020  \u001fa978-0122265518\u001fc75400.00",
                "1001 \u001faDym Clive L.",
                "24510\u001faPrinciples of Mathematical Modeling\u001fhТекст\u001fcC. L. Dym",
                "260  \u001faUSA\u001fbElsevier Inc.\u001fc2004",
                "6530 \u001faMathematical Modeling\u001faApplied Mathematics\u001faeng",
                "952  \u001fFComputational Sciences/ Вычислительные науки");
        var record = MegaProMarcRecordParser.parse(item);
        assertThat(record.title()).isEqualTo("Principles of Mathematical Modeling");
        assertThat(record.author()).isEqualTo("Dym Clive L.");
        assertThat(record.isbn()).isEqualTo("978-0122265518");
        assertThat(record.publicationYear()).isEqualTo("2004");
        assertThat(record.resourceType()).isEqualTo("Текст");
        assertThat(record.disciplineTagsCsv()).isEqualTo("Mathematical Modeling|Applied Mathematics|eng");
        assertThat(record.language()).isNull();
        assertThat(record.discipline()).isNull();
    }

    @Test
    void preservesKazakhTextAndRepeatedAuthorsIdentifiersAndLanguages() {
        var record = MegaProMarcRecordParser.parse(String.join("\u001e",
                "24510\u001faАқпараттық жүйелер :\u001fbоқу құралы",
                "1001 \u001faӘ. Автор", "7001 \u001faБ. Автор", "7001 \u001faӘ. Автор",
                "020  \u001fa978-1", "020  \u001fa978-2",
                "0410 \u001fakaz\u001farus", "650  \u001faДеректер", "653  \u001faДеректер"));
        assertThat(record.title()).isEqualTo("Ақпараттық жүйелер : оқу құралы");
        assertThat(record.author()).isEqualTo("Ә. Автор; Б. Автор");
        assertThat(record.isbn()).isEqualTo("978-1 / 978-2");
        assertThat(record.language()).isEqualTo("kaz / rus");
        assertThat(record.disciplineTagsCsv()).isEqualTo("Деректер");
    }

    @Test
    void readsPositional008LanguageAndPublication264WithoutUsingCopyrightDate() {
        var record = MegaProMarcRecordParser.parse(String.join("\u001e",
                "008 \u001f0" + " ".repeat(35) + "eng  ",
                "264 4\u001fc2025", "260  \u001fc2022", "264 1\u001fc2023"));
        assertThat(record.language()).isEqualTo("eng");
        assertThat(record.publicationYear()).isEqualTo("2023");
    }

    @Test
    void fallsBackToResponsibilityAndIssnAndAcceptsOnlyWebResourceUrls() {
        var record = MegaProMarcRecordParser.parse(String.join("\u001e",
                "24510\u001faCollection\u001fcEditorial board",
                "022  \u001fa1234-5678",
                "856  \u001fujavascript:alert(1)", "856  \u001fuhttps://library.example.test/book/1"));
        assertThat(record.author()).isEqualTo("Editorial board");
        assertThat(record.isbn()).isEqualTo("1234-5678");
        assertThat(record.url()).isEqualTo("https://library.example.test/book/1");
    }

    @Test
    void rejectsUnrecognizedRecordEncodingInsteadOfImportingGarbledMetadata() {
        assertThatThrownBy(() -> MegaProMarcRecordParser.parse("<record>unknown serialization</record>"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MARC field header");
        assertThat(MegaProMarcRecordParser.parse(null).title()).isNull();
    }
}
