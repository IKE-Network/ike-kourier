/**
 * The v0 kourier contract: core classes, the workstream interfaces and the golden kouriers.
 */
module network.ike.kourier {
    requires transitive dev.ikm.tinkar.schema;
    requires dev.ikm.jpms.protobuf;

    exports network.ike.kourier;
    exports network.ike.kourier.api;
    exports network.ike.kourier.golden;
}
