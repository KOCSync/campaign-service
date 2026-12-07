package com.coreflows.campaign.infra.persistence;

import com.coreflows.campaign.core.application.port.out.TaskRevisionRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TaskRevisionJdbcAdapter implements TaskRevisionRepositoryPort {
    private static final RowMapper<Revision> ROW = (rs, row) -> {
        Timestamp previous = rs.getTimestamp("previous_deadline");
        return new Revision(rs.getObject("draft_id", UUID.class), rs.getObject("task_id", UUID.class),
                rs.getObject("campaign_id", UUID.class), rs.getObject("koc_id", UUID.class),
                rs.getObject("business_user_id", UUID.class), rs.getString("task_title"),
                previous == null ? null : previous.toInstant(), rs.getTimestamp("new_deadline").toInstant(),
                rs.getTimestamp("submitted_at").toInstant(), rs.getTimestamp("recorded_at").toInstant());
    };

    private final JdbcTemplate jdbc;

    public TaskRevisionJdbcAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Revision> find(UUID draftId) {
        return jdbc.query("SELECT * FROM task_revisions WHERE draft_id = ?", ROW, draftId).stream().findFirst();
    }

    @Override
    public void save(Revision revision) {
        jdbc.update("""
                INSERT INTO task_revisions (draft_id, task_id, campaign_id, koc_id, business_user_id,
                    task_title, previous_deadline, new_deadline, submitted_at, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, revision.draftId(), revision.taskId(), revision.campaignId(), revision.kocId(),
                revision.businessUserId(), revision.taskTitle(),
                revision.previousDeadline() == null ? null : Timestamp.from(revision.previousDeadline()),
                Timestamp.from(revision.newDeadline()), Timestamp.from(revision.submittedAt()),
                Timestamp.from(revision.recordedAt()));
    }

    @Override
    public List<Revision> listLateSubmissions(int limit, long offset) {
        return jdbc.query("""
                SELECT * FROM task_revisions WHERE submitted_at > previous_deadline
                ORDER BY recorded_at DESC, draft_id DESC LIMIT ? OFFSET ?
                """, ROW, limit, offset);
    }
}
