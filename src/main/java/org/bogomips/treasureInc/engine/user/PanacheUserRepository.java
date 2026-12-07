package org.bogomips.treasureInc.engine.user;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.tutorial.UserTutorial;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Users in PostgreSQL. The private key is stored hashed and salted ({@link PrivateKeyHash}): a user is read by its
 * public key, then the given private key is checked against the stored hash.
 */
@ApplicationScoped
class PanacheUserRepository implements UserService.Repository {

    @Override
    public Uni<UserInfo> login(String publicKey, String privateKey) {
        return Panache.withTransaction(() -> findByPublicKey(publicKey).map(user -> {
            if (!keyMatches(user, privateKey)) {
                return null;
            }
            if (!PrivateKeyHash.isSalted(user.privateKey)) {
                // a key still in clear (account older than update_010_private_key_hash.sql): hashed on the way
                user.privateKey = PrivateKeyHash.hash(privateKey);
            }
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            user.lastLogin = now;
            user.updatedAt = now;
            return user.toInfo();
        }));
    }

    @Override
    public Uni<UserInfo> authenticate(String publicKey, String privateKey) {
        return Panache.withSession(() -> findByPublicKey(publicKey)
                .map(user -> keyMatches(user, privateKey) ? user.toInfo() : null));
    }

    @Override
    public Uni<Boolean> exists(String publicKey) {
        return Panache.withSession(() -> User.count("publicKey", publicKey)).map(n -> n > 0);
    }

    @Override
    public Uni<Void> updateBalance(int userId, int money, int gems) {
        return Panache.withTransaction(() -> User.<User>findById(userId).invoke(user -> {
            if (user != null) {
                user.money = money;
                user.gems = gems;
                user.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
            }
        })).replaceWithVoid();
    }

    @Override
    public Uni<UserInfo> create(String publicKey, String privateKey, int money) {
        User user = new User();
        user.publicKey = publicKey;
        user.privateKey = PrivateKeyHash.hash(privateKey);
        user.money = money;
        user.gems = 0;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        user.createdAt = now;
        user.updatedAt = now;
        user.lastLogin = now;
        // a new player starts the tutorial: its step is written with it (an older account has none: finished)
        return Panache.withTransaction(() -> user.<User>persist()
                .call(created -> UserTutorial.start(created.id).persist())).map(User::toInfo);
    }

    private static Uni<User> findByPublicKey(String publicKey) {
        return User.<User>find("publicKey", publicKey).firstResult();
    }

    private static boolean keyMatches(User user, String privateKey) {
        return user != null && PrivateKeyHash.matchesDatabaseValue(privateKey, user.privateKey);
    }
}
