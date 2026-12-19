package world.lab;

import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.rocketmq.broker.BrokerController;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.*;
import org.apache.rocketmq.client.producer.*;
import org.apache.rocketmq.common.*;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.namesrv.NamesrvConfig;
import org.apache.rocketmq.namesrv.NamesrvController;
import org.apache.rocketmq.remoting.netty.*;
import org.apache.rocketmq.store.config.MessageStoreConfig;
import org.junit.jupiter.api.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** A real single broker and Java clients. No production topics, credentials or database. */
class RocketDeliveryTest {
    private static final String HOST = "127.0.0.1";
    private static final String TOPIC = "LabThumbnail";

    private static NettyServerConfig loopback() {
        var netty = new NettyServerConfig();
        netty.setBindAddress(HOST);
        netty.setListenPort(0);
        return netty;
    }

    @Test void brokerRedeliversAfterPublicationWithoutSecondResult() throws Exception {
        // Windows may keep mapped CommitLog files open until this test JVM exits.
        var root = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "rocket-");
        var settings = new NamesrvConfig();
        settings.setRocketmqHome(root.toString());
        settings.setKvConfigPath(root.resolve("kv.json").toString());
        settings.setConfigStorePath(root.resolve("namesrv.properties").toString());
        settings.setNeedWaitForService(false);
        // Match BrokerStartup: the NameServer decodes topic registration according to this version.
        System.setProperty("rocketmq.remoting.version", Integer.toString(MQVersion.CURRENT_VERSION));
        var internal = new NettyClientConfig();
        internal.setScanAvailableNameSrv(false);
        var names = new NamesrvController(settings, loopback(), internal);
        try {
            assertTrue(names.initialize());
            names.start();
            String address = HOST + ":" + names.getRemotingServer().localListenPort();
            var config = new BrokerConfig();
            config.setNamesrvAddr(address);
            config.setBrokerIP1(HOST);
            config.setBrokerIP2(HOST);
            config.setBrokerName("world-lab");
            config.setRocketmqHome(root.toString());
            var store = new MessageStoreConfig();
            store.setStorePathRootDir(root.toString());
            store.setStorePathCommitLog(root.resolve("commitlog").toString());
            store.setMappedFileSizeCommitLog(8 * 1024 * 1024);
            store.setMappedFileSizeConsumeQueue(20 * 4096);
            store.setMessageIndexEnable(false);
            store.setEnableCompaction(false);
            store.setTimerWheelEnable(false);
            var broker = new BrokerController(config, loopback(), new NettyClientConfig(), store);
            try {
                assertTrue(broker.initialize());
                // Fail before start even when an IDE forgot to copy the SPI resource.
                assertInstanceOf(SingleReplica.class, broker.getMessageStore().getHaService());
                assertEquals(HOST, broker.getNettyServerConfig().getBindAddress());
                var topics = broker.getTopicConfigManager();
                topics.updateTopicConfig(new TopicConfig(TOPIC, 1, 1));
                // Make the retry queue discoverable at the first rebalance, before the first heartbeat.
                topics.updateTopicConfig(new TopicConfig(MixAll.getRetryTopic("lab_reader"), 1, 1));
                broker.start();
                // The broker's nameserver connection becomes usable asynchronously.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                while (names.getRouteInfoManager().pickupTopicRouteData(TOPIC) == null) {
                    assertTrue(System.nanoTime() < deadline, "Missing broker registration for lab topic");
                    TimeUnit.MILLISECONDS.sleep(200);
                    broker.registerBrokerAll(true, false, true);
                }
                exercise(address);
            } finally { broker.shutdown(); }
        } finally { names.shutdown(); }
    }

    private void exercise(String address) throws Exception {
        var producer = new DefaultMQProducer("lab_sender");
        producer.setNamesrvAddr(address);
        producer.setVipChannelEnabled(false);
        producer.setDefaultTopicQueueNums(1);
        var consumer = new DefaultMQPushConsumer("lab_reader");
        consumer.setNamesrvAddr(address);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setConsumeThreadMin(1);
        consumer.setConsumeThreadMax(1);
        consumer.setMaxReconsumeTimes(2);
        consumer.subscribe(TOPIC, "*");
        var renders = new AtomicInteger();
        var observed = new CompletableFuture<Integer>();
        try (var dispatch = new ThumbnailDispatch(key -> "preview-" + renders.incrementAndGet())) {
            consumer.registerMessageListener((MessageListenerConcurrently) (batch, ctx) -> {
                try {
                    var msg = batch.getFirst();
                    var key = new String(msg.getBody(), UTF_8);
                    assertEquals("job-42", key);
                    var result = dispatch.submit(key).get(5, TimeUnit.SECONDS);
                    if (result == ThumbnailDispatch.Result.PUBLISHED) {
                        assertEquals(0, msg.getReconsumeTimes());
                        ctx.setDelayLevelWhenNextConsume(1);
                        return RECONSUME_LATER; // Work completed, but the handler reported failure.
                    }
                    if (msg.getReconsumeTimes() > 0) observed.complete(msg.getReconsumeTimes());
                } catch (Throwable failure) { observed.completeExceptionally(failure); }
                return CONSUME_SUCCESS;
            });
            try {
                producer.start();
                var ack = producer.send(new Message(TOPIC, "job-42".getBytes(UTF_8)));
                assertEquals(SendStatus.SEND_OK, ack.getSendStatus());
                consumer.start();
                int redeliveries = observed.get(40, TimeUnit.SECONDS);
                assertEquals(1, renders.get());
                assertEquals("preview-1", dispatch.thumbnail("job-42"));
                System.out.printf("PASS RocketMQ SEND_OK: reconsumeTimes=%d, published=1%n", redeliveries);
            } finally {
                try { consumer.shutdown(); } finally { producer.shutdown(); }
            }
        }
    }
}
