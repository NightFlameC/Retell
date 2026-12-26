package com.retell.config;

import com.retell.auth.User;
import com.retell.auth.UserRepository;
import com.retell.course.Course;
import com.retell.course.CourseRepository;
import com.retell.course.LearningSession;
import com.retell.course.SessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Fixed demo records only. They are synthetic, clearly labelled and only inserted under the demo profile.
 */
@Component
@Profile("demo")
public class DemoDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);
    private static final UUID DEMO_USER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID DEMO_COURSE = UUID.fromString("00000000-0000-4000-8000-000000000101");
    private static final UUID DEMO_SESSION = UUID.fromString("00000000-0000-4000-8000-000000000201");
    private final UserRepository users;
    private final CourseRepository courses;
    private final SessionRepository sessions;
    private final PasswordEncoder encoder;

    public DemoDataInitializer(UserRepository users, CourseRepository courses, SessionRepository sessions,
                               PasswordEncoder encoder) {
        this.users = users;
        this.courses = courses;
        this.sessions = sessions;
        this.encoder = encoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Instant now = Instant.now();
        if (users.findByEmailIgnoreCase("demo@retell.local").isEmpty()) {
            User user = new User();
            user.id = DEMO_USER;
            user.email = "demo@retell.local";
            user.displayName = "演示同学";
            user.passwordHash = encoder.encode("RetellDemo123!");
            user.createdAt = now;
            user.updatedAt = now;
            users.save(user);
        }
        if (courses.findById(DEMO_COURSE).isEmpty()) {
            Course course = new Course();
            course.id = DEMO_COURSE;
            course.ownerId = DEMO_USER;
            course.name = "高等数学（演示课程）";
            course.description = "用于公开演示的合成课程，不含任何真实课堂或个人信息。";
            course.createdAt = now;
            course.updatedAt = now;
            courses.save(course);
        }
        if (sessions.findById(DEMO_SESSION).isEmpty()) {
            LearningSession session = new LearningSession();
            session.id = DEMO_SESSION;
            session.courseId = DEMO_COURSE;
            session.title = "第 3 讲：导数与连续性（演示）";
            session.startedAt = now.minus(1, ChronoUnit.DAYS);
            session.location = "演示数据";
            session.createdAt = now;
            session.updatedAt = now;
            sessions.save(session);
        }
        log.info("Demo profile is ready: synthetic course/session seeded; demo@retell.local");
    }
}
