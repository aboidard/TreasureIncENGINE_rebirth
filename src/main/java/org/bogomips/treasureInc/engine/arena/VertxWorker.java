package org.bogomips.treasureInc.engine.arena;

import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.function.Supplier;

/** On a worker thread; what follows runs on the event loop again, where the database needs to be. */
@ApplicationScoped
class VertxWorker implements ArenaService.Worker {

    private final Vertx vertx;

    VertxWorker(Vertx vertx) {
        this.vertx = vertx;
    }

    @Override
    public <T> Uni<T> run(Supplier<T> work) {
        return vertx.executeBlocking(work::get, false);
    }
}
