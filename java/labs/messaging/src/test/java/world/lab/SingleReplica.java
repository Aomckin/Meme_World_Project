package world.lab;

import org.apache.rocketmq.store.ha.DefaultHAService;

/** Test-only RocketMQ SPI: no replicas and no wildcard replication listener on the host. */
public final class SingleReplica extends DefaultHAService {
    @Override public void start() { }
    @Override public void shutdown() { }
}
