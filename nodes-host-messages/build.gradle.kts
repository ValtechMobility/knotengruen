// Message catalog of the host bridge nodes (namespace knotengruen-host/host)
// (DECISIONS D48): data only; the node code refers to the texts by key.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.messages")
}

messages {
    objectName.set("HostMessages")
}
