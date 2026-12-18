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
                student_number,first_name,last_name,years_of_service,grade_level
                123456,Ada,Lovelace,3,senior
                a-778,Grace,Hopper,,
                """);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.created()).isEqualTo(2);
        Student ada = students.findByStudentNumber("123456").orElseThrow();
        assertThat(ada.getYearsOfService()).isEqualTo(3);
        assertThat(ada.getGradeLevel()).isEqualTo(GradeLevel.SENIOR);
        // A new student with no years of service starts at 1 (first season), like the Add form.
        Student grace = students.findByStudentNumber("A-778").orElseThrow();
        assertThat(grace.getYearsOfService()).isEqualTo(1);
        assertThat(grace.getGradeLevel()).isNull();
    }

    @Test
    void emptyCellsKeepAnExistingStudentsYearsAndGrade() {
        Student ada = createStudent("111", "Ada", "Lovelace");
        ada.setYearsOfService(4);
        ada.setGradeLevel(GradeLevel.JUNIOR);
        students.save(ada);
        createStudent("222", "Grace", "Hopper");             // years Not set

        StudentImportService.Result result = run("""
                student_number,first_name,last_name,years_of_service,grade_level
                111,Ada,King,,
                222,Grace,Hopper,,Freshman
                """);

        assertThat(result.succeeded()).isTrue();
        Student reloadedAda = students.findByStudentNumber("111").orElseThrow();
        assertThat(reloadedAda.getLastName()).isEqualTo("King");
        assertThat(reloadedAda.getYearsOfService()).isEqualTo(4);
        assertThat(reloadedAda.getGradeLevel()).isEqualTo(GradeLevel.JUNIOR);
        // An existing "Not set" stays Not set (the new-student default of 1 is NOT applied).
        Student grace = students.findByStudentNumber("222").orElseThrow();
        assertThat(grace.getYearsOfService()).isNull();
        assertThat(grace.getGradeLevel()).isEqualTo(GradeLevel.FRESHMAN);
    }

    @Test
    void filesWithTheOldGraduationYearColumnAreRefused() {
        StudentImportService.Result result = run("""
                student_number,first_name,last_name,graduation_year
                111,Ada,Lovelace,2027
                """);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errors()).extracting(StudentImportService.RowError::message)
                .anyMatch(m -> m.contains("Graduation year is no longer used"));
        assertThat(students.count()).isZero();
    }

    @Test
    void badYearsOrGradesAreReportedByLine() {
        StudentImportService.Result result = run("""
                student_number,first_name,last_name,years_of_service,grade_level
                111,Ada,Lovelace,13,
                222,Grace,Hopper,two,
                333,Alan,Turing,1,Eighth
                """);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errors()).extracting(StudentImportService.RowError::line).containsExactly(2L, 3L, 4L);
        assertThat(students.count()).isZero();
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
                student_number,first_name,last_name,years_of_service
                111,Ada,Lovelace,2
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
