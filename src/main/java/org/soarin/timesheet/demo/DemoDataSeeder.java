package org.soarin.timesheet.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.GradeLevel;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds three obviously fake students so you can try the kiosk without real data.
 *
 * <p>Only active with the {@code demo} Spring profile ({@code SPRING_PROFILES_ACTIVE=demo} in
 * {@code .env}), and only when the roster is completely empty. Don't use it on the real Pi.
 *
 * <p>Demo IDs: {@code DEMO-1001}, {@code DEMO-1002}, {@code DEMO-1003}. They show the three
 * kinds of years of service (issue #47): a returning Senior, a first-season Freshman, and one
 * "Not set" (like every existing student straight after the v2.0.0 update), so the Students list's
 * "not set" reminder and filter have something to show.
 *
 * <p>({@code ApplicationRunner} beans run once, right after the application has started.)
 */
@Component
@Profile("demo")
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final StudentRepository students;

    public DemoDataSeeder(StudentRepository students) {
        this.students = students;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (students.count() > 0) {
            log.info("Demo profile active but the roster is not empty; not adding demo students");
            return;
        }
        students.save(demo("DEMO-1001", "Ada", "Lovelace", 3, GradeLevel.SENIOR));
        students.save(demo("DEMO-1002", "Grace", "Hopper", 1, GradeLevel.FRESHMAN));
        students.save(demo("DEMO-1003", "Alan", "Turing", null, null));
        log.info("Demo profile: added 3 fake students (IDs DEMO-1001..DEMO-1003)");
    }

    private static Student demo(String id, String first, String last, Integer years, GradeLevel grade) {
        Student s = new Student(id, first, last);
        s.setYearsOfService(years);
        s.setGradeLevel(grade);
        return s;
    }
}
