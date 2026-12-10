/**
 * The v0 kourier contract: core classes, the workstream interfaces, the golden kouriers, and
 * the node-side implementations: the file-based node, the transports and failsafe, the key vault
 * and the replay harness.
 */
module network.ike.kourier {
    requires transitive dev.ikm.tinkar.schema;
    requires dev.ikm.jpms.protobuf;
    requires org.evrete.core;

    exports network.ike.kourier;
    exports network.ike.kourier.api;
    exports network.ike.kourier.golden;
    exports network.ike.kourier.keys;
    exports network.ike.kourier.node.file;
    exports network.ike.kourier.replay;
    exports network.ike.kourier.transport;
}
