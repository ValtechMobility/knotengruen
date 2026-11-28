// Message catalogs of Knotengruen's own node types (namespaces knotengruen-extra/<type>)
// (DECISIONS D48): data only; the node code refers to the texts by key.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.messages")
}

messages {
    objectName.set("ExtraMessages")
}
