package tn.fss.ferforge.server.core;

/**
 * Where the main space's record tells the server about the other spaces (tenants). A
 * {@code space-created} entry in the main record names the space and the fingerprint of its
 * organizer's one-time code; the server opens the space when the entry is written and again at every
 * start, when the record is read. Only the main space's engine has one.
 */
public interface SpaceRegistry {

    /** The other spaces, id to title, in id order (for the owner's console). */
    java.util.Map<String, String> titles();

    /** Whether a space with this id is open already. */
    boolean exists(String spaceId);

    /** Opens the space; {@code organizerCodeHash} is the fingerprint of the code its organizer enrolls with. */
    void open(String spaceId, String title, String organizerCodeHash);
}
