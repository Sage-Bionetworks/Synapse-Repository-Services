CREATE TABLE IF NOT EXISTS `CURATION_TASK_RUN`
(
    `ID`                    BIGINT                                                  NOT NULL,
    `ETAG`                  CHAR(36)                                                NOT NULL,
    `TASK_ID`               BIGINT                                                  NOT NULL,
    `STATE`                 ENUM('PENDING','RUNNING','COMPLETED','NEEDS_ATTENTION') NOT NULL,
    `ATTEMPTS`              INT                                                     NOT NULL DEFAULT 0,
    `NEXT_ATTEMPT_ON`       TIMESTAMP(3)                                            NULL,
    `REFRESH_TOKEN_ID`      BIGINT                                                  NULL,
    `RESULT_FILE_HANDLE_ID` BIGINT                                                  NULL,
    `MODIFIED_ON`           TIMESTAMP(3)                                            NOT NULL,
    `HEARTBEAT_SECONDS`     INT                                                     NOT NULL,
    `RUN`                   JSON                                                    NOT NULL,
    PRIMARY KEY (`ID`),
    CONSTRAINT `CURATION_TASK_RUN_REFRESH_TOKEN_ID` UNIQUE (`REFRESH_TOKEN_ID`),
    CONSTRAINT `CURATION_TASK_RUN_TASK_ID_FK` FOREIGN KEY (`TASK_ID`) REFERENCES `CURATION_TASK` (`ID`) ON DELETE CASCADE,
    CONSTRAINT `CURATION_TASK_RUN_REFRESH_TOKEN_ID_FK` FOREIGN KEY (`REFRESH_TOKEN_ID`) REFERENCES `OAUTH_REFRESH_TOKEN` (`ID`) ON DELETE SET NULL,
    INDEX `CURATION_TASK_RUN_STATE_NEXT_ATTEMPT_ON_IDX` (`STATE`, `NEXT_ATTEMPT_ON`),
    INDEX `CURATION_TASK_RUN_STATE_MODIFIED_ON_IDX` (`STATE`, `MODIFIED_ON`),
    INDEX `CURATION_TASK_RUN_STATE_ID_IDX` (`STATE`, `ID`),
    INDEX `CURATION_TASK_RUN_TASK_ID_STATE_IDX` (`TASK_ID`, `STATE`)
)
