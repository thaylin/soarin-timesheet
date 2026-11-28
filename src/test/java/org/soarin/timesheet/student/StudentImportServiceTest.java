package org.soarin.timesheet.student;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests for the CSV roster import ({@link StudentImportService}). */
class StudentImportServiceTest extends IntegrationTest {

    @Autowired
    private StudentImportService importer;

    private StudentImportService.Result run(String csv) {
        return importer.importCsv(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "test");
    }

    @Test
    void importsAValidFile() {
        StudentImportService.Result result = run("""
                student_number,first_name,last_name,graduation_year
                123456,Ada,Lovelace,2027
                a-778,Grace,Hopper,
                """);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.created()).isEqualTo(2);
        Student grace = students.findByStudentNumber("A-778").orElseThrow();
        assertThat(grace.getGraduationYear()).isNull();
        assertThat(students.findByStudentNumber("123456").orElseThrow().getGraduationYear()).isEqualTo(2027);
    }

    @Test
    void handlesExcelStyleFiles() {
        // Byte-order mark, Windows line endings, "Title Case" headers in a different order,
        // a quoted name containing a comma, and a trailing empty column.
        StudentImportService.Result result = run("﻿Last Name,First Name,Student Number,\r\n"
                + "\"Smith, Jr.\",John,9001,\r\n");

        assertThat(result.succeeded()).isTrue();
        Student john = students.findByStudentNumber("9001").orElseThrow();
        assertThat(john.getLastName()).isEqualTo("Smith, Jr.");
        assertThat(john.getFirstName()).isEqualTo("John");
    }

    @Test
    void updatesExistingStudentsAndReactivatesInactiveOnes() {
        createStudent("111", "Ada", "Lovelace");
        Student grace = createStudent("222", "Grace", "Hopper");
        grace.setActive(false);
        students.save(grace);
        createStudent("333", "Alan", "Turing");

        StudentImportService.Result result = run("""
                student_number,first_name,last_name
                111,Ada,King
                222,Grace,Hopper
                333,Alan,Turing
                444,Katherine,Johnson
                """);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.created()).isEqualTo(1);
        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.reactivated()).isEqualTo(1);
        assertThat(result.unchanged()).isEqualTo(1);
        assertThat(students.findByStudentNumber("111").orElseThrow().getLastName()).isEqualTo("King");
        assertThat(students.findByStudentNumber("222").orElseThrow().isActive()).isTrue();
    }

    @Test
    void studentsMissingFromTheFileAreLeftAlone() {
        createStudent("111", "Ada", "Lovelace");

        run("student_number,first_name,last_name\n222,Grace,Hopper\n");

        assertThat(students.findByStudentNumber("111").orElseThrow().isActive()).isTrue();
    }

    @Test
    void anyBadRowMeansNothingIsImported() {
        StudentImportService.Result result = run("""
                student_number,first_name,last_name,graduation_year
                111,Ada,Lovelace,2027
                bad id!,Grace,Hopper,
                333,,Turing,
                444,Katherine,Johnson,soon
                """);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errors()).extracting(StudentImportService.RowError::line).containsExactly(3L, 4L, 5L);
        assertThat(students.count()).isZero();
    }

    @Test
    void duplicateIdsInTheFileAreAnError() {
        StudentImportService.Result result = run("""
                student_number,first_name,last_name
                111,Ada,Lovelace
                111,Grace,Hopper
                """);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errors().get(0).message()).contains("more than once");
        assertThat(students.count()).isZero();
    }

    @Test
    void missingRequiredColumnIsAnError() {
        StudentImportService.Result result = run("student_number,first_name\n111,Ada\n");

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errors().get(0).message()).contains("last_name");
    }

    @Test
    void headerOnlyFileIsAnError() {
        assertThat(run("student_number,first_name,last_name\n").succeeded()).isFalse();
    }

    @Test
    void brokenCsvIsAnError() {
        StudentImportService.Result result = run("student_number,first_name,last_name\n111,\"Ada,Lovelace\n");

        assertThat(result.succeeded()).isFalse();
        assertThat(students.count()).isZero();
    }
}
