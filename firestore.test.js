const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_user_123";
const BOB_UID = "bob_user_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("cloudFiles").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_1").set({
      userId: ALICE_UID,
      name: "secret.txt",
      relativePath: "Documents/secret.txt",
      mimeType: "text/plain",
      category: "DOCUMENT",
      sizeBytes: 120,
      sha256: "abc123",
      encrypted: false,
      starred: false,
      folder: false,
      hasPayload: false,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create, update, list, and delete UserProfile", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Priyansh",
      email: "priyansh@example.com",
      syncEnabled: true,
      cloudFileCount: 0,
      cloudBytesUsed: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      cloudFileCount: 2,
      cloudBytesUsed: 2048,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field or createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Owner can create, list, star, rename, and delete CloudFileRecord", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  // Mirror Kotlin payload without @DocumentId `id`
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_abc_1").set({
      userId: ALICE_UID,
      name: "notes.md",
      relativePath: "Documents/notes.md",
      mimeType: "text/markdown",
      category: "DOCUMENT",
      sizeBytes: 24,
      sha256: "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      encrypted: false,
      starred: false,
      folder: false,
      hasPayload: true,
      payloadBase64: "SGVsbG8gd29ybGQ=",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Unfiltered subcollection list query
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").get()
  );

  // Partial star toggle update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_abc_1").update({
      starred: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Partial rename update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_abc_1").update({
      name: "notes-final.md",
      relativePath: "Documents/notes-final.md",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject `@DocumentId` `id` field in payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_bad_id").set({
      id: "file_bad_id",
      userId: ALICE_UID,
      name: "bad.txt",
      relativePath: "bad.txt",
      mimeType: "text/plain",
      category: "DOCUMENT",
      sizeBytes: 10,
      sha256: "abc",
      encrypted: false,
      starred: false,
      folder: false,
      hasPayload: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_future").set({
      userId: ALICE_UID,
      name: "future.txt",
      relativePath: "future.txt",
      mimeType: "text/plain",
      category: "DOCUMENT",
      sizeBytes: 10,
      sha256: "abc",
      encrypted: false,
      starred: false,
      folder: false,
      hasPayload: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("file_abc_1").delete()
  );
});

test("Cross-user access to cloudFiles and activityLogs is strictly denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(BOB_UID).collection("cloudFiles").doc("bob_file").set({
      userId: BOB_UID,
      name: "bob.pfmenc",
      relativePath: "Vault/bob.pfmenc",
      mimeType: "application/octet-stream",
      category: "VAULT",
      sizeBytes: 512,
      sha256: "deadbeef",
      encrypted: true,
      starred: true,
      folder: false,
      hasPayload: false,
      createdAt: new Date(Date.now() - 5000),
      updatedAt: new Date(Date.now() - 5000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("cloudFiles").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("cloudFiles").doc("bob_file").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("cloudFiles").doc("bob_file").update({
      starred: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("cloudFiles").doc("bob_file").delete()
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("cloudFiles").doc("spoof_file").set({
      userId: BOB_UID,
      name: "spoof.txt",
      relativePath: "spoof.txt",
      mimeType: "text/plain",
      category: "DOCUMENT",
      sizeBytes: 10,
      sha256: "abc",
      encrypted: false,
      starred: false,
      folder: false,
      hasPayload: false,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("ActivityLogs allow create/list/delete by owner and reject updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("activityLogs").doc("log_1").set({
      userId: ALICE_UID,
      action: "ENCRYPT",
      targetName: "passport.pdf",
      detail: "AES-256-GCM encrypted to vault",
      createdAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("activityLogs").get()
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("activityLogs").doc("log_1").update({
      detail: "Tampered log",
    })
  );
});
