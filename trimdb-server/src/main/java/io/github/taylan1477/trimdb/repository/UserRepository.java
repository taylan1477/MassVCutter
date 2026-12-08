package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByGoogleSub(String googleSub);
    Optional<UserEntity> findByEmail(String email);
}
