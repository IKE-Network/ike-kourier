/**
 * The curator's view: {@link network.ike.kourier.curator.view.CuratorView} shows the kouriers
 * waiting at a curator station, the message of the one chosen and what each service recommends,
 * and records the person's decision through the station's command.
 *
 * <p>A host does not build the view itself. It asks {@link java.util.ServiceLoader} for {@link
 * network.ike.kourier.curator.view.CuratorPanel}s and shows each one's region where it shows
 * panels: IKE Dashboard as a tab, Komet as a tool, {@link
 * network.ike.kourier.curator.view.CuratorApp} as its own window.
 */
package network.ike.kourier.curator.view;
