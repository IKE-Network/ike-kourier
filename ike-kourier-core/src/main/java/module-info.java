/**
 * The v0 kourier contract: core classes, the workstream interfaces, the golden kouriers, and
 * the implementations: the file-based station, the transports and failsafe, the key vault, the
 * replay harness, the capability registry, the kernel, the turn policy, the scoring
 * and language services, the IMAP mail adapter, the effector and the service runner.
 */
module network.ike.kourier {
    requires transitive dev.ikm.tinkar.schema;
    requires dev.ikm.jpms.protobuf;
    requires org.evrete.core;
    requires jakarta.mail;
    requires org.eclipse.angus.mail;
    requires java.net.http;
    requires tools.jackson.databind;
    requires org.jsoup;

    exports network.ike.kourier;
    exports network.ike.kourier.api;
    exports network.ike.kourier.curator;
    exports network.ike.kourier.effect;
    exports network.ike.kourier.golden;
    exports network.ike.kourier.kernel;
    exports network.ike.kourier.keys;
    exports network.ike.kourier.mail.imap;
    exports network.ike.kourier.mail.reading;
    exports network.ike.kourier.station.app;
    exports network.ike.kourier.station.file;
    exports network.ike.kourier.policy;
    exports network.ike.kourier.registry;
    exports network.ike.kourier.replay;
    exports network.ike.kourier.runner;
    exports network.ike.kourier.service.language;
    exports network.ike.kourier.service.scoring;
    exports network.ike.kourier.transport;
}
