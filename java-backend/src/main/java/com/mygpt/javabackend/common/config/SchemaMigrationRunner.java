package com.mygpt.javabackend.common.config;

import com.mygpt.javabackend.common.repository.SchemaMigrationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SchemaMigrationRunner implements ApplicationRunner {

    private final SchemaMigrationRepository schemaMigrationRepository;

    @Override
    public void run(ApplicationArguments args) {
        if (schemaMigrationRepository.countProfileImageUrlColumnsNeedingLargeText() > 0) {
            schemaMigrationRepository.enlargeUserProfileImageUrlColumn();
        }
        schemaMigrationRepository.createMembershipPlanTable();
        schemaMigrationRepository.createUserMembershipTable();
        schemaMigrationRepository.createMembershipUsageDailyTable();
        schemaMigrationRepository.createMembershipOrderTable();
        schemaMigrationRepository.createMembershipActivationCodeTable();
        schemaMigrationRepository.createMembershipAuditLogTable();
        schemaMigrationRepository.createChatStreamSessionTable();
        schemaMigrationRepository.createChatStreamEventTable();
    }
}
