import java.sql.*;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Optional demo data (SV_DEMO=true), so visitors can sign in and explore a working college straight away.
 * It is only added to an empty install (no user accounts yet). Faces are not included: enrol them from the camera.
 *
 *   Admin    admin@smartvision.demo    / Admin@123
 *   Faculty  faculty@smartvision.demo  / Faculty@123
 *   Student  RA2311003010001           / Student@123
 */
public final class Demo {

    private Demo() {}

    public static boolean enabled() {
        return "true".equalsIgnoreCase(Config.get("demo", "false"));
    }

    public static void seedIfEmpty() {
        if (!enabled()) return;
        try (Connection c = Database.connect()) {
            if (Api.intValue(c, "SELECT COUNT(*) FROM users") > 0) return;
            c.setAutoCommit(false);
            seed(c);
            c.commit();
            System.out.println("[OK] Demo college data added (SV_DEMO=true).");
        } catch (SQLException e) {
            System.out.println("[WARN] Could not add demo data: " + e.getMessage());
        }
    }

    private static void seed(Connection c) throws SQLException {
        int cse = Api.intValue(c, "SELECT id FROM departments WHERE code='CSE'");
        int aiml = Api.intValue(c, "SELECT id FROM departments WHERE code='AIML'");

        // ---- Faculty and staff accounts ----
        int fAdmin = Api.insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, qualification, joined_on)" +
                " VALUES (?,?,?,?,?,?,?,?)", "EMP1001", "Dr. K. Ramesh", cse, "Professor & Head", "admin@smartvision.demo",
                "9000000001", "Ph.D. (CSE)", "2012-06-01");
        int fPriya = Api.insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, qualification, joined_on)" +
                " VALUES (?,?,?,?,?,?,?,?)", "EMP1024", "Dr. Priya Raman", cse, "Assistant Professor", "faculty@smartvision.demo",
                "9000000002", "Ph.D. (AI)", "2018-07-15");
        int fArun = Api.insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, qualification, joined_on)" +
                " VALUES (?,?,?,?,?,?,?,?)", "EMP1037", "Mr. S. Arun Kumar", cse, "Assistant Professor", "arun@smartvision.demo",
                "9000000003", "M.Tech (CSE)", "2020-01-10");
        int fDivya = Api.insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, qualification, joined_on)" +
                " VALUES (?,?,?,?,?,?,?,?)", "EMP1052", "Ms. Divya Lakshmi", aiml, "Assistant Professor", "divya@smartvision.demo",
                "9000000004", "M.E. (AI & DS)", "2021-06-21");
        Api.exec(c, "UPDATE departments SET hod_faculty_id=? WHERE id=?", fAdmin, cse);

        Api.insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id) VALUES (?,?,?,?,?,?,?)",
                "admin@smartvision.demo", Auth.hash("Admin@123"), "admin", "active", "Dr. K. Ramesh", "admin@smartvision.demo", fAdmin);
        Api.insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id) VALUES (?,?,?,?,?,?,?)",
                "faculty@smartvision.demo", Auth.hash("Faculty@123"), "faculty", "active", "Dr. Priya Raman", "faculty@smartvision.demo", fPriya);
        Api.insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id) VALUES (?,?,?,?,?,?,?)",
                "arun@smartvision.demo", Auth.hash("Faculty@123"), "faculty", "active", "Mr. S. Arun Kumar", "arun@smartvision.demo", fArun);
        // One signup waiting for approval, to show the approval flow
        Api.insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id) VALUES (?,?,?,?,?,?,?)",
                "divya@smartvision.demo", Auth.hash("Faculty@123"), "faculty", "pending", "Ms. Divya Lakshmi", "divya@smartvision.demo", fDivya);

        // ---- Students: CSE 3rd year, sections A and B ----
        String[] names = {
            "Aarav Sharma", "Ananya Reddy", "Bharath Kumar", "Deepika Nair", "Gokul Prasad", "Harini Venkat",
            "Ishaan Gupta", "Janani Srinivasan", "Karthik Raja", "Lavanya Iyer", "Manoj Varma", "Nithya Sri",
            "Pranav Menon", "Rithika Das", "Sanjay Krishnan", "Tanvi Joshi", "Varun Teja", "Yamini Rao"
        };
        List<String> sectionA = new ArrayList<>(), sectionB = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            String sec = i < 10 ? "A" : "B";
            String reg = String.format("RA23110030100%02d", i + 1);
            int sid = Api.insert(c, "INSERT INTO students (reg_no, name, department, dept_id, year, section, batch, email, phone," +
                    " parent_phone, gender) VALUES (?,?,?,?,?,?,?,?,?,?,?)", reg, names[i], "CSE", cse, 3, sec, "2023-2027",
                    reg.toLowerCase() + "@srmist.edu.in", "98400" + String.format("%05d", 10001 + i), "94440" + String.format("%05d", 20001 + i),
                    i % 2 == 0 ? "Male" : "Female");
            Api.insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, student_id) VALUES (?,?,?,?,?,?,?)",
                    reg, Auth.hash(i == 0 ? "Student@123" : reg), "student", "active", names[i], reg.toLowerCase() + "@srmist.edu.in", sid);
            (sec.equals("A") ? sectionA : sectionB).add(reg + "|" + names[i]);
        }

        // ---- Subjects ----
        int sCd = subject(c, "21CSC301T", "Compiler Design", cse, 3, "A", fPriya, 3, "Theory");
        int sAi = subject(c, "21CSC305T", "Artificial Intelligence", cse, 3, "A", fPriya, 3, "Theory");
        int sCn = subject(c, "21CSC302J", "Computer Networks", cse, 3, "A", fArun, 4, "Lab");
        int sCdB = subject(c, "21CSC301T", "Compiler Design", cse, 3, "B", fPriya, 3, "Theory");
        int sSe = subject(c, "21CSC303J", "Software Engineering", cse, 3, null, fAdmin, 4, "Theory");
        subject(c, "21AIC201T", "Machine Learning Foundations", aiml, 2, "A", fDivya, 3, "Theory");

        // ---- Two weeks of closed periods ----
        Random rnd = new Random(42);
        LocalDate day = LocalDate.now().minusDays(15);
        int[][] timetable = { { sCd, 1 }, { sCn, 3 }, { sAi, 5 }, { sCdB, 2 }, { sSe, 6 } };
        while (day.isBefore(LocalDate.now())) {
            if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                for (int[] slot : timetable) {
                    int subjectId = slot[0];
                    if (rnd.nextInt(10) < 3) continue; // not every subject every day
                    int fac = Api.intValue(c, "SELECT faculty_id FROM subjects WHERE id=?", subjectId);
                    int sess = Api.insert(c, "INSERT INTO class_sessions (subject_id, faculty_id, session_date, period, topic, status," +
                            " started_at, closed_at) VALUES (?,?,?,?,?,'closed',?,?)", subjectId, fac, day.toString(), slot[1],
                            "Unit " + (1 + rnd.nextInt(5)) + " lecture", day + " 09:00:00", day + " 09:50:00");
                    List<String> roster = new ArrayList<>();
                    if (subjectId == sSe) { roster.addAll(sectionA); roster.addAll(sectionB); }
                    else if (subjectId == sCdB) roster.addAll(sectionB);
                    else roster.addAll(sectionA);
                    for (String r : roster) {
                        String reg = r.split("\\|")[0], name = r.split("\\|")[1];
                        // A few students attend less often, so the 75% shortage list has entries
                        int chance = reg.endsWith("04") || reg.endsWith("13") ? 55 : reg.endsWith("09") ? 68 : 90;
                        int roll = rnd.nextInt(100);
                        String status = roll < chance ? "Present" : roll < chance + 3 ? "OD" : "Absent";
                        String method = "Present".equals(status) ? (rnd.nextInt(10) < 8 ? "auto" : "manual") : "manual";
                        Api.insert(c, "INSERT INTO attendance (student_name, student_id, status, method, confidence, session_id," +
                                " subject_id, time_stamp) VALUES (?,?,?,?,?,?,?,?)", name, reg, status, method,
                                "auto".equals(method) ? 0.6 + rnd.nextInt(35) / 100.0 : null, sess, subjectId, day + " 09:05:00");
                    }
                }
            }
            day = day.plusDays(1);
        }
    }

    private static int subject(Connection c, String code, String name, int dept, int year, String section, int faculty,
                               int credits, String type) throws SQLException {
        return Api.insert(c, "INSERT INTO subjects (code, name, dept_id, year, section, semester, faculty_id, credits, type)" +
                " VALUES (?,?,?,?,?,?,?,?,?)", code, name, dept, year, section, "Sem " + (year * 2 - 1), faculty, credits, type);
    }
}
