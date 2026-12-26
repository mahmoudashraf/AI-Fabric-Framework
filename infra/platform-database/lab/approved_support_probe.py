"""Private, disposable Support runtime acceptance. Supply verified inputs only; never discover a bucket."""
import hashlib
import json
import re
import time


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def validate(inputs, approval):
    owner = inputs["owner"]
    require(inputs["schemaVersion"] == 1 and inputs["region"] == "eu-north-1"
            and inputs["datasetId"] == "support-documents" and owner == approval["owner"]
            and inputs["bindingRef"] == approval["binding"] and inputs["prefix"].endswith("/")
            and digest(inputs["prefix"]) == approval["prefix"] and inputs["bucket"] == approval["bucket"],
            "Wrong approval boundary")
    rows = inputs["documents"]
    require(len(rows) == len({r["reference"] for r in rows}) == 14
            and all(type(r["publicApproved"]) is bool and r["processing"] and r["size"] > 0
                    and r["versionId"] not in (None, "", "null") and r["etag"]
                    and not set(r["reference"].split("/")) & {"", ".", ".."}
                    and re.fullmatch("[a-f0-9]{64}", r["sha256"]) for r in rows)
            and sum(r["publicApproved"] for r in rows) == 12, "Invalid file review")
    return rows


def check(row, response):
    require(response["objectLocatorDigest"] == digest(row["reference"])
            and response["contentLength"] == row["size"]
            and response["etagDigest"] == digest(row["etag"])
            and response["providerVersionDigest"] == digest(row["versionId"])
            and response["visibility"] == "tenant" and response["datasetId"] == "support-documents"
            and re.fullmatch("[a-zA-Z0-9_-]{1,128}", response["sourceId"]), "Source revision mismatch")


def verify_vectors(api, data, ids, public, chunks):
    name, tenant = data["collection"], data["handle"]
    require([c["class"] for c in api("schema")["classes"]] == [name], "Unexpected search collection")
    require([t["name"] for t in api("schema/" + name + "/tenants")] == [tenant], "Unexpected tenant")
    query = "objects?class=" + name + "&tenant=" + tenant + "&include=vector&limit=200"
    objects = api(query)["objects"]
    require(len(objects) == chunks and 14 <= chunks < 200, "Unexpected vector count")
    sources = set()
    for row in objects:
        meta = json.loads(row["properties"]["raw"])
        expected = dict(data["owner"], datasetId="support-documents", _aiDocumentVisibility="tenant")
        sid = meta["_aiDocumentSourceId"]
        require(len(row["vector"]) == 1024 and all(meta.get(k) == v for k, v in expected.items())
                and sid in ids and meta.get("publicationStatus") == ("PUBLIC_APPROVED" if sid in public else None),
                "Ownership, publication or vector mismatch")
        sources.add(sid)
    require(sources == set(ids), "Incomplete index")
    print("Checked every vector:", len(objects), "x 1024, one tenant, 12 public, 2 private")


def verify_visitor_answer(reply, ids, public, guide):
    text = reply.get("answer") or ""
    evidence = json.dumps([reply.get("sources"), reply.get("ragResponse")])
    exposed = json.dumps(reply)
    require(guide in public and reply.get("success") and not reply.get("actions")
            and "TXT" in text and "CNAME" in text
            and (guide in evidence or ids[guide]["reference"] in evidence)
            and all(s not in exposed and ids[s]["reference"].rsplit("/", 1)[-1] not in exposed
                    for s in ids if s not in public), "Grounded reply not confirmed")


def exercise(call, data, api, mode):
    require(mode in ("preview", "index", "answer"), "Unknown mode")
    docs = validate(data["selection"], data)

    def read(path):
        return call("documents/" + path, "documents:read")

    call("documents/sources", deny=True)
    call("documents/sources", "chat:query", deny=True)
    call("documents/sources", "documents:read", wrong=True, deny=True)
    auth = call("chat/me/auth-context", "chat:query")
    require(all(auth[k] == data["owner"][k] for k in ("customerId", "tenantId", "deploymentId")),
            "Incorrect test identity")
    require(read("sources") == [] and call("chat/me/conversations", "chat:conversations") == [],
            "Runtime not empty")
    read("source-connector/status")
    public, ids = set(), {}
    chunks = 0
    for row in docs:
        meta = {"sourceCategory": "customer-document"}
        if row["publicApproved"]:
            meta["publicationStatus"] = "PUBLIC_APPROVED"
        body = dict(datasetId="support-documents", objectReference=row["reference"], visibility="tenant", metadata=meta)
        registered = call("documents/sources", "documents:register", body)
        check(row, registered)
        sid = registered["sourceId"]
        require(sid not in ids, "Duplicate source")
        ids[sid] = row
        if row["publicApproved"]:
            public.add(sid)
        path = "sources/" + sid
        settings = read(path + "/preparation")
        require(settings["configuration"]["processing"] == row["processing"], "Processing changed")
        preview = read(path + "/preview")
        check(row, preview["source"])
        require(preview["documentCount"] > 0 and preview["chunkCount"] > 0 and preview["totalContentLength"] > 0
                and all(w.get("code") == "METADATA_KEY_DROPPED" and w.get("field") in
                        {"charset", "chunk_index", "parent_document_id", "source", "total_chunks"}
                        for w in preview["warnings"]), "Unreviewed document preview")
        chunks += preview["chunkCount"]
    print("14 registrations, processing profiles, versions, previews verified; chunks", chunks)
    if mode == "preview":
        return
    visitor = call("public/chat/session", body={})["token"]
    other = call("public/chat/session", body={})["token"]
    require(visitor and other and visitor != other, "Missing visitor isolation")
    call("documents/sources", visitor=visitor, deny=True)
    for i, (sid, row) in enumerate(ids.items(), 1):
        path = "sources/" + sid
        receipt = call("documents/" + path + "/index", "documents:index", {})
        require(receipt["source"]["sourceId"] == sid, "Wrong receipt")
        for attempt in range(45):
            status = read(path)["source"]
            check(row, status)
            require(status["sourceId"] == sid, "Source changed")
            if status["status"] == "ACTIVE" and status["activeVersion"] == status["candidateVersion"]:
                break
            require(status["status"] == "INDEXING" and not status.get("failureCode"), "Index failed")
            time.sleep(2)
        else:
            raise RuntimeError("Index did not settle")
        print("Active", i)
    require({r["sourceId"] for r in read("sources") if r["status"] == "ACTIVE"} == set(ids), "Index incomplete")
    verify_vectors(api, data, ids, public, chunks)
    q = "For a standalone Engage app, is my own domain required? If I use one, what do TXT and CNAME do?"
    request = dict(query=q, limit=5)
    call("documents/retrieval-proof", "documents:read", request, wrong=True, deny=True)
    proof = call("documents/retrieval-proof", "documents:read", request)
    referenced = {e["sourceId"] for e in proof["evidence"]}
    # The tenant's document manager can inspect private sources. Visitors cannot.
    print("Owner proof:", len(referenced), "distinct sources,", len(referenced - public), "non-public")
    require(referenced and referenced <= ids.keys(), "Unexpected owner evidence")
    call("documents/retrieval-proof", body=request, visitor=visitor, deny=True)
    guide = [s for s in referenced if ids[s]["reference"] == data["guide"]]
    require(len(guide) == 1 and guide[0] in public, "Expected public guide not found")
    print("Matched approved domain guide; cross-tenant retrieval rejected")
    if mode != "answer":
        return
    path = "chat/me/conversations"
    conversation = "support-rebuild-drill"
    send = path + "/" + conversation + "/messages"
    call(send, body=dict(query=q), deny=True)
    reply = call(send, body=dict(query=q), visitor=visitor)
    verify_visitor_answer(reply, ids, public, guide[0])
    require([r["id"] for r in call(path, visitor=visitor)] == [conversation]
            and call(path, visitor=other) == [], "Conversation isolation failed")
    call(path + "/" + conversation, visitor=other, deny=True)
    print("Grounded answer, exact source, no actions, private conversation checks passed")
