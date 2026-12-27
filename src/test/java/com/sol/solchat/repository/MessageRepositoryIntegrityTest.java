package com.sol.solchat.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sol.solchat.domain.Message;
import com.sol.solchat.dto.ChatMessageResponse;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Message 저장 무결성 테스트.
 * chat_db_test 전용 계정으로만 실행하며, 스키마는 사전 준비 후 validate만 수행한다.
 */
@DataJpaTest
@ActiveProfiles("message-integrity")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MessageRepositoryIntegrityTest {

    private static final String TEST_DATABASE = "chat_db_test";
    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String MYSQL_INTEGRITY_SQLSTATE = "23000";
    private static final AtomicLong ID_SEQUENCE = new AtomicLong(
            9_200_000_000_000_000L + Math.abs(System.nanoTime() % 1_000_000L)
    );

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    private TransactionTemplate transactionTemplate;
    private final Set<Long> createdMessageIds = new LinkedHashSet<>();

    @BeforeEach
    void setUp() throws SQLException {
        transactionTemplate = new TransactionTemplate(transactionManager);
        SqlCaptureInspector.clear();
        createdMessageIds.clear();
        assertConnectedToTestDatabase();
    }

    @AfterEach
    void tearDown() throws SQLException {
        SqlCaptureInspector.clear();
        if (createdMessageIds.isEmpty()) {
            return;
        }
        assertConnectedToTestDatabase();
        transactionTemplate.executeWithoutResult(status -> {
            for (Long id : createdMessageIds) {
                messageRepository.findById(id).ifPresent(messageRepository::delete);
            }
            entityManager.flush();
        });
        createdMessageIds.clear();
    }

    @Test
    @DisplayName("빌더로 만든 신규 메시지는 isNew=true 이다")
    void builderCreatedMessageIsNew() {
        Message message = Message.builder()
                .id(nextId())
                .roomId(nextId())
                .senderId(1L)
                .content("안녕하세요")
                .type("CHAT")
                .build();

        assertThat(message.isNew()).isTrue();
    }

    @Test
    @DisplayName("isNew 상태는 JSON 응답에 노출되지 않는다")
    void isNewIsNotExposedInJson() throws Exception {
        Message message = Message.builder()
                .id(nextId())
                .roomId(nextId())
                .senderId(1L)
                .content("안녕하세요")
                .type("CHAT")
                .sentAt(1L)
                .build();

        ObjectMapper objectMapper = new ObjectMapper();
        String entityJson = objectMapper.writeValueAsString(message);
        String responseJson = objectMapper.writeValueAsString(new ChatMessageResponse(message));

        assertThat(entityJson).doesNotContain("\"new\"");
        assertThat(entityJson).doesNotContain("isNew");
        assertThat(responseJson).doesNotContain("\"new\"");
        assertThat(responseJson).doesNotContain("isNew");
    }

    @Test
    @DisplayName("정상적인 신규 ID는 INSERT로 저장된다")
    void saveNewMessageInsertsRow() {
        Long messageId = nextId();
        Long roomId = nextId();
        SqlCaptureInspector.clear();

        persistCommitted(Message.builder()
                .id(messageId)
                .roomId(roomId)
                .senderId(1L)
                .content("안녕하세요")
                .type("CHAT")
                .build());

        List<String> sqls = SqlCaptureInspector.snapshot();
        assertThat(sqls).isNotEmpty();
        assertThat(sqls).anyMatch(sql -> isChatMessageSql(sql, "insert"));
        assertThat(sqls).noneMatch(sql -> isChatMessageSql(sql, "update"));
        assertThat(sqls).noneMatch(sql -> isChatMessageSql(sql, "select"));

        Message saved = loadCommittedMessage(messageId);
        assertThat(saved).isNotNull();
        assertThat(saved.getId()).isEqualTo(messageId);
        assertThat(saved.getRoomId()).isEqualTo(roomId);
        assertThat(saved.getSenderId()).isEqualTo(1L);
        assertThat(saved.getContent()).isEqualTo("안녕하세요");
        assertThat(saved.getType()).isEqualTo("CHAT");
        assertThat(saved.getSentAt()).isNotNull();
        assertThat(countRowsById(messageId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("이미 존재하는 ID 저장은 거부되고 기존 메시지가 보존된다")
    void duplicateIdSaveIsRejectedAndOriginalPreserved() {
        Long messageId = nextId();
        persistCommitted(Message.builder()
                .id(messageId)
                .roomId(10L)
                .senderId(1L)
                .content("안녕하세요")
                .type("CHAT")
                .build());

        Message original = loadCommittedMessage(messageId);
        assertThat(original).isNotNull();
        Long originalSentAt = original.getSentAt();
        String originalType = original.getType();

        SqlCaptureInspector.clear();

        Throwable thrown = null;
        try {
            transactionTemplate.executeWithoutResult(status -> {
                messageRepository.save(Message.builder()
                        .id(messageId)
                        .roomId(20L)
                        .senderId(2L)
                        .content("반갑습니다")
                        .type("CHAT")
                        .build());
                entityManager.flush();
            });
        } catch (Throwable t) {
            thrown = t;
        }

        assertThat(thrown)
                .as("중복 ID 저장은 실패해야 합니다")
                .isNotNull();

        SQLException duplicateKey = findMysqlDuplicateKey(thrown);
        assertThat(duplicateKey != null)
                .as("근본 원인은 MySQL PK 중복(1062/23000)이어야 합니다")
                .isTrue();
        assertThat(duplicateKey.getErrorCode()).isEqualTo(MYSQL_DUPLICATE_ENTRY);
        assertThat(duplicateKey.getSQLState()).isEqualTo(MYSQL_INTEGRITY_SQLSTATE);
        assertThat(duplicateKey.getMessage())
                .contains("Duplicate entry")
                .contains(String.valueOf(messageId))
                .contains("PRIMARY");

        List<String> sqls = SqlCaptureInspector.snapshot();
        assertThat(sqls.stream().anyMatch(sql -> isChatMessageSql(sql, "insert")))
                .as("중복 저장 시 chat_message INSERT가 시도되어야 합니다")
                .isTrue();
        assertThat(sqls.stream().noneMatch(sql -> isChatMessageSql(sql, "update"))).isTrue();

        Message after = loadCommittedMessage(messageId);
        assertThat(after).isNotNull();
        assertThat(after.getId()).isEqualTo(messageId);
        assertThat(after.getRoomId()).isEqualTo(10L);
        assertThat(after.getSenderId()).isEqualTo(1L);
        assertThat(after.getContent()).isEqualTo("안녕하세요");
        assertThat(after.getType()).isEqualTo(originalType);
        assertThat(after.getSentAt()).isEqualTo(originalSentAt);
        assertThat(countRowsById(messageId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("기존 메시지 조회 기능이 유지된다")
    void existingMessageQueriesStillWork() {
        Long olderId = nextId();
        Long newerId = nextId();
        Long roomId = nextId();

        persistCommitted(Message.builder()
                .id(olderId)
                .roomId(roomId)
                .senderId(1L)
                .content("첫번째")
                .type("CHAT")
                .build());
        persistCommitted(Message.builder()
                .id(newerId)
                .roomId(roomId)
                .senderId(2L)
                .content("두번째")
                .type("CHAT")
                .build());

        // @PrePersist가 sentAt을 현재 시각으로 덮어쓰므로, 커밋 후 테스트 DB에서만 시각을 고정한다.
        setSentAt(olderId, 1_000L);
        setSentAt(newerId, 2_000L);

        transactionTemplate.executeWithoutResult(status -> {
            entityManager.clear();

            Message found = messageRepository.findById(olderId).orElse(null);
            assertThat(found).isNotNull();
            assertThat(found.getContent()).isEqualTo("첫번째");
            assertThat(found.isNew()).isFalse();

            Slice<Message> slice = messageRepository.findByRoomIdOrderBySentAtDesc(roomId, PageRequest.of(0, 20));
            assertThat(slice.getContent()).extracting(Message::getId).containsExactly(newerId, olderId);

            assertThat(messageRepository.findTopByRoomIdOrderByIdDesc(roomId))
                    .isPresent()
                    .get()
                    .extracting(Message::getId)
                    .isEqualTo(newerId);

            assertThat(messageRepository.countByRoomIdAndIdGreaterThan(roomId, olderId)).isEqualTo(1);
        });
    }

    private void persistCommitted(Message message) {
        transactionTemplate.executeWithoutResult(status -> {
            messageRepository.save(message);
            entityManager.flush();
        });
        createdMessageIds.add(message.getId());
    }

    private Message loadCommittedMessage(Long id) {
        return transactionTemplate.execute(status -> {
            entityManager.clear();
            return messageRepository.findById(id).orElse(null);
        });
    }

    private long countRowsById(Long id) {
        Long count = transactionTemplate.execute(status ->
                ((Number) entityManager
                        .createNativeQuery("SELECT COUNT(*) FROM chat_message WHERE id = :id")
                        .setParameter("id", id)
                        .getSingleResult()).longValue()
        );
        return count == null ? 0L : count;
    }

    private void setSentAt(Long id, long sentAt) {
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery("UPDATE chat_message SET sent_at = :sentAt WHERE id = :id")
                    .setParameter("sentAt", sentAt)
                    .setParameter("id", id)
                    .executeUpdate();
            entityManager.clear();
        });
    }

    private void assertConnectedToTestDatabase() throws SQLException {
        String url = environment.getProperty("spring.datasource.url", "");
        String expectedUser = environment.getProperty("spring.datasource.username", "");
        assertThat(url)
                .as("MessageRepositoryIntegrityTest는 chat_db_test에만 연결해야 합니다")
                .contains("/" + TEST_DATABASE);
        assertThat(expectedUser)
                .as("MessageRepositoryIntegrityTest는 TEST_DB_USERNAME 전용 계정을 사용해야 합니다")
                .isEqualTo(environment.getProperty("TEST_DB_USERNAME"));

        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getCatalog())
                    .as("실제 연결된 데이터베이스가 chat_db_test가 아닙니다")
                    .isEqualTo(TEST_DATABASE);
        }
    }

    private SQLException findMysqlDuplicateKey(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlException
                    && sqlException.getErrorCode() == MYSQL_DUPLICATE_ENTRY
                    && MYSQL_INTEGRITY_SQLSTATE.equals(sqlException.getSQLState())) {
                return sqlException;
            }
            current = current.getCause();
        }
        return null;
    }

    private boolean isChatMessageSql(String sql, String prefix) {
        String normalized = sql.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith(prefix) && normalized.contains("chat_message");
    }

    private long nextId() {
        return ID_SEQUENCE.incrementAndGet();
    }
}
