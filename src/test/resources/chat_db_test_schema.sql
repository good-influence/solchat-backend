-- MessageRepositoryIntegrityTest 전용 스키마.
-- ddl-auto=validate가 엔티티와 맞는지 확인할 수 있도록 미리 준비한다.

CREATE TABLE IF NOT EXISTS `user` (
  `id` bigint NOT NULL,
  `nickname` varchar(255) NOT NULL,
  `password` varchar(255) NOT NULL,
  `username` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `chat_room` (
  `id` bigint NOT NULL,
  `chat_key` varchar(255) NOT NULL,
  `created_at` bigint NOT NULL,
  `last_message` varchar(255) DEFAULT NULL,
  `last_message_id` bigint DEFAULT NULL,
  `last_sent_at` bigint DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  `type` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_room_chat_key` (`chat_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `chat_participant` (
  `id` bigint NOT NULL,
  `chat_room_id` bigint NOT NULL,
  `last_read_message_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_participant_room_user` (`chat_room_id`,`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `chat_message` (
  `id` bigint NOT NULL,
  `content` text NOT NULL,
  `room_id` bigint NOT NULL,
  `sender_id` bigint NOT NULL,
  `sent_at` bigint NOT NULL,
  `type` varchar(255) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `friend` (
  `id` bigint NOT NULL,
  `status` varchar(255) DEFAULT NULL,
  `friend_user_id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_friend_user_friend` (`user_id`,`friend_user_id`),
  KEY `idx_friend_friend_user_id` (`friend_user_id`),
  CONSTRAINT `fk_friend_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`),
  CONSTRAINT `fk_friend_friend_user` FOREIGN KEY (`friend_user_id`) REFERENCES `user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
