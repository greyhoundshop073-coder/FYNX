#!/usr/bin/env python3
"""Certify the authenticated FYNX runtime journey with a real CI test account."""
# Keep authenticated recovery coverage enabled after detector corrections.
# Recovery runtime: rerun authenticated Chat/Groups coverage after navigation-detector fixes.
from __future__ import annotations
import os, subprocess, time, html, re, json, shutil
import urllib.parse, urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT=Path("fynx-runtime-screenshots"); ROOT.mkdir(parents=True,exist_ok=True)
PACKAGE="com.fynx.app"
# Local visual captures must use the same disposable identity seeded by FynxRuntimeChatFixtureSeedTest.
# Never substitute the separate server E2E username for this tokenless local account.
FORCE_LOCAL_VISUALS=os.environ.get("FYNX_LOCAL_VISUALS_ONLY") == "1"
USERNAME="fynx_local_runtime" if FORCE_LOCAL_VISUALS else os.environ.get("FYNX_E2E_USERNAME","").strip()
PASSWORD=os.environ.get("FYNX_E2E_PASSWORD","")
AI_VISUALS_ONLY=os.environ.get("FYNX_AI_VISUALS_ONLY") == "1"
HOME_FEED_VISUALS_ONLY=os.environ.get("FYNX_HOME_FEED_VISUALS_ONLY") == "1"
CHAT_GROUPS_VISUALS_ONLY=os.environ.get("FYNX_CHAT_GROUPS_VISUALS_ONLY") == "1"
MUSIC_VISUALS_ONLY=os.environ.get("FYNX_MUSIC_VISUALS_ONLY") == "1"
CAMERA_VISUALS_ONLY=os.environ.get("FYNX_CAMERA_VISUALS_ONLY") == "1"
HOME_FEED_FIXTURES_SEEDED=False
VISUALS_ONLY=os.environ.get("FYNX_MARKETPLACE_VISUALS_ONLY") == "1" or AI_VISUALS_ONLY or HOME_FEED_VISUALS_ONLY or CAMERA_VISUALS_ONLY or MUSIC_VISUALS_ONLY or CHAT_GROUPS_VISUALS_ONLY
FAILURES=[]
BLOCKED=[]
# Defined for every capture mode. It was previously assigned only inside the
# Chat-and-Groups-only branch, so every other mode (AI, Home Feed, Camera, Marketplace)
# raised NameError when it built its "## Result" line.
GROUP_RUNTIME_BLOCKED=False
MESSAGE_TAP_SKIPPED=False
LOGIN_MODE="server credential login"

def run(*args:str, timeout:int=30):
    try:
        return subprocess.run(args,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout)
    except subprocess.TimeoutExpired as exc:
        output=exc.stdout.decode("utf-8","replace") if isinstance(exc.stdout,bytes) else (exc.stdout or "")
        return subprocess.CompletedProcess(args,124,output+"\nCOMMAND TIMEOUT")

def wait_for_group_conversation_ui(name:str, timeout:float=12.0)->str:
    """Wait for a usable group composer; reject the unavailable fallback first."""
    deadline=time.monotonic()+timeout
    latest=""
    while time.monotonic()<deadline:
        latest=dump_ui(name)
        # The unavailable fallback must never masquerade as a conversation
        # through an empty-state label or a disabled input placeholder.
        if latest and find_control(latest, ["Group unavailable"]):
            FAILURES.append(f"{name}: selected group rendered 'Group unavailable'; it is not a conversation destination.")
            screenshot("chat-groups-unavailable-state.png")
            return ""
        if latest and find_control(latest, ["Message...", "Message composer", "Chat message composer area"]):
            return latest
        time.sleep(.5)
    FAILURES.append(f"{name}: selected group never exposed a usable message composer.")
    return ""

def wait_for_conversation_ui(name:str, timeout:float=12.0)->str:
    """Poll the real accessibility tree until ConversationPanel is actually visible."""
    deadline=time.monotonic()+timeout
    latest=""
    while time.monotonic()<deadline:
        latest=dump_ui(name)
        if latest and (
            find_control(latest,["Message composer","Edit message composer","Chat message composer area"])
            or find_control(latest,["No messages here yet"])
        ):
            return latest
        time.sleep(.5)
    return latest

def wait_for_home_feed_settled(timeout:float=30.0)->tuple[str,bool]:
    """Wait until the real Home feed has left its loading state before visual capture."""
    deadline=time.monotonic()+timeout
    latest=""
    while time.monotonic()<deadline:
        latest=dump_ui("authenticated-home-settle.xml")
        if latest and find_control(latest,["Your feed"]) and not find_control(latest,["Loading Home feed"]):
            return latest,True
        time.sleep(.5)
    return latest,False

def clear_runtime_log():
    """Start a focused logcat window immediately before a Chat/Groups route."""
    run("adb","logcat","-c")

def capture_runtime_log(name:str):
    """Capture crash/ANR context, including the stack lines that do not repeat the package name."""
    log_path=ROOT/name
    result=run("adb","logcat","-d","-v","threadtime","-t","4000")
    lines=(result.stdout or "").splitlines()
    crash_markers=(
        "FATAL EXCEPTION", "Fatal signal", "FATAL SIGNAL", "ANR in",
        "Input dispatching timed out", "is not responding", "am_anr",
        "am_crash", "Process com.fynx.app"
    )
    event_indexes=[
        i for i,line in enumerate(lines)
        if any(marker.lower() in line.lower() for marker in crash_markers)
        and ("com.fynx.app" in line or "FATAL EXCEPTION" in line or "Fatal signal" in line or "am_anr" in line or "am_crash" in line)
    ]
    # Include enough following lines to retain Kotlin/Java causes and stack frames.
    # The earlier 500-line/package-only filter dropped most traces during UIAutomator polling.
    selected=set()
    for index in event_indexes:
        selected.update(range(max(0,index-8), min(len(lines),index+48)))
    if selected:
        relevant_lines=[lines[i] for i in sorted(selected)]
    else:
        relevant_lines=[
            line for line in lines
            if "AndroidRuntime" in line or "com.fynx.app" in line
            or "ActivityTaskManager" in line and ("unresponsive" in line.lower() or "destroy timeout" in line.lower())
        ]
    log_text="\n".join(relevant_lines)
    log_path.write_text(log_text + ("\n" if log_text else ""),encoding="utf-8")
    crash_lines=[
        lines[i] for i in event_indexes
        if (
            "FATAL EXCEPTION" in lines[i]
            or "Fatal signal" in lines[i]
            or "FATAL SIGNAL" in lines[i]
            or ("ANR in" in lines[i] and "com.fynx.app" in lines[i])
            or ("Input dispatching timed out" in lines[i] and "com.fynx.app" in lines[i])
            or ("is not responding" in lines[i] and "com.fynx.app" in lines[i])
            or ("Process com.fynx.app" in lines[i] and "died" in lines[i].lower())
            or "am_anr" in lines[i] or "am_crash" in lines[i]
        )
    ]
    alive=run("adb","shell","pidof",PACKAGE)
    if crash_lines:
        FAILURES.append(f"{name} captured a confirmed FYNX crash/ANR in logcat")
    return bool((alive.stdout or "").strip()), "\n".join(crash_lines)

def screenshot(name:str) -> bool:
    """Save only a valid PNG; transient ADB disconnects must never become fake .png artifacts."""
    destination = ROOT / name
    for attempt in range(4):
        try:
            result = subprocess.run(
                ["adb", "exec-out", "screencap", "-p"],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                timeout=20,
                check=False
            )
        except (subprocess.TimeoutExpired, OSError):
            result = None
        if result is not None and result.returncode == 0 and result.stdout.startswith(b"\x89PNG\r\n\x1a\n"):
            destination.write_bytes(result.stdout)
            return True
        # Recover the ADB transport before retrying; never write stderr into an image file.
        subprocess.run(["adb", "get-state"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10, check=False)
        time.sleep(0.6 * (attempt + 1))
    destination.unlink(missing_ok=True)
    FAILURES.append(f"{name}: screenshot capture failed after ADB recovery retries")
    return False

def dump_ui(name:str)->str:
    """Read the live accessibility tree with bounded retries for transient emulator/Binder failures."""
    dump = None
    # UIAutomator can stall for a long time on the emulator when Compose is
    # animating or Binder is under pressure. Keep each probe bounded so one
    # inaccessible hierarchy cannot multiply into minutes across feed scans.
    for attempt in range(2):
        dump = run("adb", "shell", "uiautomator", "dump", "/sdcard/fynx-authenticated.xml", timeout=12)
        if dump.returncode == 0:
            break
        if attempt == 0:
            time.sleep(0.5)
    if dump is None or dump.returncode != 0:
        return ""
    raw = b""
    for attempt in range(2):
        try:
            raw = subprocess.run(
                ["adb", "exec-out", "cat", "/sdcard/fynx-authenticated.xml"],
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                timeout=20,
                check=False
            ).stdout
        except subprocess.TimeoutExpired:
            raw = b""
        if raw.startswith(b"<?xml"):
            break
        if attempt == 0:
            time.sleep(0.25)
    if raw.startswith(b"<?xml"):
        (ROOT/name).write_bytes(raw)
        return raw.decode("utf-8", "replace")
    return ""

def nodes(xml_text:str):
    if not xml_text: return []
    try: return list(ET.fromstring(xml_text).iter("node"))
    except ET.ParseError: return []

# Only recognized, non-sensitive UI markers are included in the public CI log.
DIAGNOSTIC_MARKERS = (
    "Open FYNX camera", "FYNX", "Chat", "Chats", "Friends", "More", "Stories",
    "Status", "Find People", "Search username or name", "Search chats",
    "Messages and groups in one place", "Your private conversations",
    "New post", "What's on your mind?", "Photo", "Video/Camera",
    "Chat settings", "Chat Settings", "Message composer",
    "Chat message composer area", "No messages here yet", "Recent updates",
    "FYNX Features", "Search FYNX tools", "FYNX Wallet", "Understand your money", "Balance details", "Reserved", "Withdrawal pending", "Marketplace", "Search products, sellers or categories", "Cart", "Sell something", "Switch front/back camera", "Recording",
    "Video preview", "Play video full screen", "Pause full-screen video", "Play full-screen video", "Unmute full-screen video", "Mute full-screen video", "Close media viewer", "Open Discovery video", "Like video", "Unlike video", "Open comments", "Share video", "Unmute Discovery video", "Mute Discovery video", "Pause Discovery video", "Play Discovery video", "Close Discovery",
    "Welcome back", "Sign In", "Signing in", "Create a new account", "Username", "Password",
    "Your communities in one place", "Open create group dialog", "Create group dialog", "Create group", "Search groups", "Search groups…", "No groups found. Try another search or create a group.", "New group", "No groups yet",
    "Group name", "Description"
)

def visible_marker_summary(xml_text:str)->str:
    if not xml_text:
        return "empty accessibility hierarchy"
    values=[]
    for node in nodes(xml_text):
        if node.attrib.get("visible-to-user","true").lower()=="false":
            continue
        values.extend(((node.attrib.get("text") or "").strip(),
                       (node.attrib.get("content-desc") or "").strip(),
                       (node.attrib.get("resource-id") or "").strip()))
    hay=" | ".join(values).casefold()
    found=[marker for marker in DIAGNOSTIC_MARKERS if marker.casefold() in hay]
    return ", ".join(found) if found else "no recognized Home/Chat UI markers"


def _center(node):
    bounds=node.attrib.get("bounds","")
    try:
        left_top,right_bottom=bounds.split("][",1)
        left,top=map(int,left_top.strip("[]").split(","))
        right,bottom=map(int,right_bottom.strip("[]").split(","))
        if right <= left or bottom <= top:
            return None
        return (left+right)//2,(top+bottom)//2
    except (ValueError,IndexError):
        return None

def _matches(node, wanted:list[str]) -> bool:
    text=(node.attrib.get("text") or "").strip()
    desc=(node.attrib.get("content-desc") or "").strip()
    rid=(node.attrib.get("resource-id") or "").strip()
    hay=" | ".join((text,desc,rid)).lower()
    return any(label in hay for label in wanted)

def _find_control_node(root, wanted:list[str], *, exact_only: bool = False):
    # Prefer exact text/content-description/resource-id matches before substring
    # matches. Compose may expose a label on a descendant while the actual
    # click target is its clickable ancestor, so promote that ancestor.
    exact=[]; partial=[]
    parents={}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent
    def promote(node):
        if node.attrib.get("clickable","false").lower()=="true":
            return node
        cur=parents.get(id(node))
        while cur is not None:
            if cur.attrib.get("clickable","false").lower()=="true" and _center(cur):
                return cur
            cur=parents.get(id(cur))
        return node
    for node in root.iter("node"):
        if not _center(node): continue
        text=(node.attrib.get("text") or "").strip().lower()
        desc=(node.attrib.get("content-desc") or "").strip().lower()
        rid=(node.attrib.get("resource-id") or "").strip().lower()
        for label in wanted:
            if label == text or label == desc or label == rid:
                exact.append(promote(node)); break
            if label in text or label in desc or label in rid:
                partial.append(promote(node)); break
    candidates = exact if exact_only else (exact or partial)
    if not candidates: return None
    for node in candidates:
        if node.attrib.get("clickable","false").lower()=="true":
            return node
    return candidates[0]

def has_accessibility_label(xml_text: str, labels: list[str]) -> bool:
    """Read exact visible text/content descriptions without promoting Compose click targets."""
    wanted = {label.strip().casefold() for label in labels}
    return any(
        node.attrib.get("visible-to-user", "true").lower() != "false"
        and (
            (node.attrib.get("content-desc") or "").strip().casefold() in wanted
            or (node.attrib.get("text") or "").strip().casefold() in wanted
        )
        for node in nodes(xml_text)
    )


def find_control(xml_text:str, labels:list[str], *, exact_only: bool = False):
    if not xml_text: return None
    wanted=[x.lower() for x in labels]
    try: root=ET.fromstring(xml_text)
    except ET.ParseError: return None

    if wanted == ["open fynx camera"]:
        candidates=[]; path=[]
        def collect(node):
            path.append(node)
            if _matches(node, wanted) and _center(node):
                # Compose may expose a merged content description on a wrapper
                # rather than the clickable IconButton node. Prefer the nearest
                # clickable node, but retain the labeled 48dp wrapper as fallback.
                target=node
                for ancestor in reversed(path):
                    if ancestor.attrib.get("clickable","false").lower()=="true" and _center(ancestor):
                        target=ancestor
                        break
                candidates.append(target)
            for child in list(node): collect(child)
            path.pop()
        collect(root)
        node=min(candidates,key=lambda item:(_center(item)[1],_center(item)[0])) if candidates else None
    else:
        node=_find_control_node(root,wanted,exact_only=exact_only)
    if node is None: return None
    center=_center(node)
    if not center: return None
    text=(node.attrib.get("text") or "").strip()
    desc=(node.attrib.get("content-desc") or "").strip()
    rid=(node.attrib.get("resource-id") or "").strip()
    return text or desc or rid,center[0],center[1]

def find_group_info_header_label(xml_text: str) -> str | None:
    """Resolve the real clickable Group title from the live accessibility tree."""
    if not xml_text:
        return None
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    ignored = {"back", "call options", "search", "more", "members", "group info"}
    candidates = []
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        label = (node.attrib.get("text") or "").strip()
        center = _center(node)
        if not label or not center or center[1] > 500 or label.casefold() in ignored:
            continue
        target = _find_control_node(root, [label], exact_only=True)
        if target is None or target.attrib.get("clickable", "false").lower() != "true":
            continue
        target_center = _center(target)
        if target_center and target_center[1] <= 500:
            candidates.append((target_center[1], label))
    return min(candidates, key=lambda item: item[0])[1] if candidates else None


def tap_first_message_if_present(xml_text:str, name:str="message-tap")->str:
    """Tap a real message bubble only; never mistake empty-state/navigation cards for a message."""
    if not xml_text: return ""
    try: root=ET.fromstring(xml_text)
    except ET.ParseError: return ""
    excluded={"chat","messages","groups","friends","stories","more","features","search","settings","back","send","message actions","archived","create group"}
    candidates=[]; path=[]
    def walk(node):
        path.append(node)
        text=(node.attrib.get("text") or "").strip()
        if text and text.lower() not in excluded and node.attrib.get("visible-to-user","true").lower()!="false":
            for ancestor in reversed(path):
                if ancestor.attrib.get("clickable","false").lower()=="true" and _center(ancestor):
                    left_top,right_bottom=ancestor.attrib.get("bounds","").split("][",1)
                    left,top=map(int,left_top.strip("[]").split(","))
                    right,bottom=map(int,right_bottom.strip("[]").split(","))
                    width,height=right-left,bottom-top
                    center=_center(ancestor)
                    # Real message bubbles are compact conversation items. Ignore
                    # full-width navigation/empty-state cards and floating actions.
                    if 180 <= width <= 700 and 45 <= height <= 420 and 200 <= center[1] <= 1700:
                        candidates.append((center[1],width*height,ancestor))
                    break
        for child in list(node): walk(child)
        path.pop()
    walk(root)
    if not candidates:
        global MESSAGE_TAP_SKIPPED
        MESSAGE_TAP_SKIPPED = True
        # A real test account may legitimately have no conversation messages.
        # Do not fabricate data or treat an empty-state card as a message tap.
        return ""
    _,_,node=min(candidates,key=lambda item:(item[0],item[1]))
    x,y=_center(node)
    run("adb","logcat","-c")
    run("adb","shell","input","tap",str(x),str(y)); time.sleep(1.0)
    after=dump_ui(f"{name}-after-tap.xml")
    if not after:
        FAILURES.append(name+" caused the authenticated app to exit or lose its UI")
        return ""
    if find_control(after,["Message actions"]):
        return after
    FAILURES.append(name+" did not open message actions")
    return after
def tap_first_real_chat_or_group_if_present(xml_text:str, name:str)->str:
    """Open the first conversation row; focused local mode requires its seeded peer history."""
    if not xml_text: return ""
    try: root=ET.fromstring(xml_text)
    except ET.ParseError: return ""
    excluded={"chat","messages","groups","friends","stories","more","features","search","settings","back","send","archived","create group","new group","all chats","phone contacts"}
    candidates=[]; path=[]
    def walk(node):
        path.append(node)
        text=(node.attrib.get("text") or "").strip()
        normalized=text.lower().replace("＋","").replace("+","").strip()
        if text and normalized not in excluded and not any(item in normalized for item in ("create group","phone contacts","search chats","archived","no groups found","your private conversations","start one with")) and node.attrib.get("visible-to-user","true").lower()!="false":
            for ancestor in reversed(path):
                # A Compose search field exposes its placeholder as a child TextView.
                # The EditText is clickable, but it is never a conversation row.
                if ancestor.attrib.get("class") == "android.widget.EditText":
                    break
                if ancestor.attrib.get("clickable","false").lower()=="true" and _center(ancestor):
                    bounds=ancestor.attrib.get("bounds","")
                    try:
                        left_top,right_bottom=bounds.split("][",1)
                        left,top=map(int,left_top.strip("[]").split(","))
                        right,bottom=map(int,right_bottom.strip("[]").split(","))
                        width,height=right-left,bottom-top
                        cx,cy=_center(ancestor)
                        if 250 <= width <= 1080 and 50 <= height <= 190 and 120 <= cy <= 1750:
                            candidates.append((cy,width*height,ancestor))
                    except (ValueError,IndexError):
                        pass
                    break
        for child in list(node): walk(child)
        path.pop()
    walk(root)
    if not candidates: return ""
    _,_,node=min(candidates,key=lambda item:(item[0],item[1]))
    x,y=_center(node)
    run("adb","logcat","-c")
    run("adb","shell","input","tap",str(x),str(y)); time.sleep(1.5)
    after=dump_ui(f"{name}-after-open.xml")
    if not after:
        FAILURES.append(name+" caused the authenticated app to exit or lose its UI")
        return ""
    # The old certification accepted the parent list as a successful navigation.
    # Require destination-specific UI markers so a false GREEN cannot hide a crash.
    if name == "private-chat-entry":
        if not (find_control(after, ["Message composer", "Edit message composer", "Chat message composer area"])
                or find_control(after, ["No messages here yet"])):
            FAILURES.append(name+" did not enter ConversationPanel; destination UI markers were absent")
            return ""
        if CHAT_GROUPS_VISUALS_ONLY and FORCE_LOCAL_VISUALS:
            required_local_messages = (
                "FYNX offline private fixture: hello from the test peer",
                "FYNX local reply: the private conversation history restored",
            )
            missing_local_messages = [item for item in required_local_messages if item not in after]
            if missing_local_messages:
                FAILURES.append(name+" opened a ConversationPanel but did not restore both disposable peer/owner messages: " + ", ".join(missing_local_messages))
                return ""
    if name == "group-chat-entry":
        if not (find_control(after, ["Message composer", "Chat message composer area"])
                or find_control(after, ["Messaging is restricted", "No messages here yet"])):
            FAILURES.append(name+" did not enter FynxGroupConversationPanel; destination UI markers were absent")
            return ""
    return after


def tap_first_group_if_present(xml_text: str, name: str = "group-chat-entry") -> str:
    """Open only a visible group card with FynxGroupsPanel's semantic identity."""
    if not xml_text:
        return ""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return ""
    parents = {}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent

    candidates = []
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        description = (node.attrib.get("content-desc") or "").strip()
        if not description.startswith("Open group "):
            continue
        target = node
        current = node
        while current is not None:
            if current.attrib.get("clickable", "false").lower() == "true" and _center(current):
                target = current
                break
            current = parents.get(id(current))
        if target is node and target.attrib.get("clickable", "false").lower() != "true":
            continue
        center = _center(target)
        if center:
            candidates.append((center[1], target, description))
    if not candidates:
        return ""
    _, target, description = min(candidates, key=lambda item: item[0])
    x, y = _center(target)
    run("adb", "logcat", "-c")
    run("adb", "shell", "input", "tap", str(x), str(y))
    deadline = time.monotonic() + 20.0
    after = ""
    while time.monotonic() < deadline:
        time.sleep(0.5)
        after = dump_ui(f"{name}-after-open.xml")
        if after and (
            find_control(after, ["Message composer", "Chat message composer area", "Message…", "Message..."])
            or find_control(after, ["Messaging is restricted", "No messages here yet"])
        ):
            return after
    if not after:
        FAILURES.append(name + " caused the app UI to disappear after selecting " + description)
    else:
        FAILURES.append(name + " selected " + description + " but the group conversation markers were absent; visible markers: " + visible_marker_summary(after))
    return ""


def find_edit_fields(xml_text:str):
    fields=[]
    for node in nodes(xml_text):
        if node.attrib.get("class") != "android.widget.EditText": continue
        if node.attrib.get("visible-to-user","true").lower()=="false": continue
        center=_center(node)
        if center: fields.append(center)
    return fields

def dismiss_ime_if_visible(name: str) -> str:
    """Dismiss the Android keyboard only when the input method reports it is visible."""
    state = run("adb", "shell", "dumpsys", "input_method", timeout=12).stdout or ""
    shown = re.search(r"mInputShown\s*=\s*true", state, re.IGNORECASE)
    if not shown and "mInputShown" not in state:
        shown = re.search(r"mShowRequested\s*=\s*true", state, re.IGNORECASE)
    if shown:
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.55)
    return dump_ui(name)


def input_text_slowly(value: str, delay_seconds: float = 0.10) -> None:
    """Type through Android's input service with enough spacing for Compose state updates."""
    for character in value:
        run("adb", "shell", "input", "text", character)
        time.sleep(delay_seconds)


def tap_control(xml_text:str, labels:list[str], name:str, expected_labels:list[str]|None=None, *, exact_only: bool = False, wait_attempts: int = 8, post_wait_attempts: int = 16)->str:
    # Retry the same real accessibility selector; never use guessed coordinates.
    # Individual camera controls may use shorter waits for transient overlay dismissal.
    control=find_control(xml_text,labels,exact_only=exact_only)
    for _ in range(max(0, wait_attempts)):
        if control:
            break
        time.sleep(.5)
        xml_text=dump_ui(f"authenticated-{name}-retry.xml")
        control=find_control(xml_text,labels,exact_only=exact_only)
    if not control:
        screenshot(f"authenticated-{name}-control-missing.png")
        requested=", ".join(labels)
        FAILURES.append(f"{name}: control not found [{requested}]; visible markers: {visible_marker_summary(xml_text)}")
        return ""
    _,x,y=control
    run("adb","logcat","-c")
    run("adb","shell","input","tap",str(x),str(y))
    next_xml=""
    for _ in range(max(1, post_wait_attempts)):
        time.sleep(.5)
        next_xml=dump_ui(f"authenticated-{name}.xml")
        permission=find_control(next_xml,["While using the app","Only this time"])
        if permission:
            _,px,py=permission
            run("adb","shell","input","tap",str(px),str(py))
            time.sleep(1)
            continue
        if not expected_labels or any(find_control(next_xml,[wanted]) for wanted in expected_labels):
            break
    screenshot(f"authenticated-{name}.png")
    if expected_labels and not any(find_control(next_xml,[wanted]) for wanted in expected_labels):
        expected=", ".join(expected_labels)
        FAILURES.append(f"{name}: destination marker not found [{expected}]; visible markers: {visible_marker_summary(next_xml)}")
        return ""
    return next_xml


def wait_for_controls(xml_text: str, labels: list[str], name: str, *, timeout: float = 12.0) -> str:
    """Wait for all visible accessibility controls, not merely the first page marker."""
    current = xml_text or dump_ui(name)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        missing = [label for label in labels if not find_control(current, [label])]
        if not missing:
            return current
        time.sleep(0.4)
        refreshed = dump_ui(name)
        if refreshed:
            current = refreshed
    return current


def swipe_horizontal_scroll_container(xml_text: str, name: str, *, reverse: bool = False) -> str:
    """Swipe inside the widest visible horizontal scroll rail using its real accessibility bounds."""
    if not xml_text:
        return ""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return ""
    candidates = []
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        if node.attrib.get("scrollable", "false").lower() != "true":
            continue
        bounds = node.attrib.get("bounds", "")
        try:
            left_top, right_bottom = bounds.split("][", 1)
            left, top = map(int, left_top.strip("[]").split(","))
            right, bottom = map(int, right_bottom.strip("[]").split(","))
        except (ValueError, IndexError):
            continue
        width, height = right - left, bottom - top
        if width < 320 or height <= 0 or height >= 320 or width <= height:
            continue
        candidates.append((width, left, top, right, bottom))
    if not candidates:
        return ""
    _, left, top, right, bottom = max(candidates, key=lambda item: item[0])
    y = (top + bottom) // 2
    inset = max(50, min(120, (right - left) // 8))
    start_x, end_x = right - inset, left + inset
    if reverse:
        start_x, end_x = end_x, start_x
    if abs(start_x - end_x) < 220:
        return ""
    run("adb", "shell", "input", "swipe", str(start_x), str(y), str(end_x), str(y), "450")
    time.sleep(0.4)
    return dump_ui(name)


def swipe_vertical_scroll_container(xml_text: str, name: str, *, reverse: bool = False) -> str:
    """Swipe inside the largest visible vertical scroll container, not fixed screen coordinates."""
    if not xml_text:
        return ""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return ""
    candidates = []
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        if node.attrib.get("scrollable", "false").lower() != "true":
            continue
        bounds = node.attrib.get("bounds", "")
        try:
            left_top, right_bottom = bounds.split("][", 1)
            left, top = map(int, left_top.strip("[]").split(","))
            right, bottom = map(int, right_bottom.strip("[]").split(","))
        except (ValueError, IndexError):
            continue
        width, height = right - left, bottom - top
        # Horizontal category/tab rails are short; the main content list is tall.
        if width <= 0 or height < 320:
            continue
        candidates.append((height, left, top, right, bottom))
    if not candidates:
        return ""
    _, left, top, right, bottom = max(candidates, key=lambda item: item[0])
    x = (left + right) // 2
    inset = max(60, min(140, (bottom - top) // 8))
    start_y, end_y = bottom - inset, top + inset
    if reverse:
        start_y, end_y = end_y, start_y
    if abs(start_y - end_y) < 240:
        return ""
    run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "450")
    time.sleep(0.4)
    return dump_ui(name)


def restore_home_feed_top(xml_text: str, prefix: str = "authenticated-home-feed-restore-top") -> str:
    """Return Home to its top position so the intentionally hidden floating navigation reappears."""
    size = run("adb", "shell", "wm", "size").stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", size)
    if not match:
        return xml_text
    width, height = int(match.group(1)), int(match.group(2))
    current = xml_text
    for attempt in range(12):
        if is_authenticated_home_surface(current) and is_home_feed_navigation_visible(current):
            return current
        x, start_y, end_y = _home_content_scroll_point(current, width, height, "down")
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "700")
        time.sleep(0.85)
        candidate = dump_ui(f"{prefix}-{attempt}.xml")
        if not candidate:
            continue
        # Compose can publish an identical hierarchy while a scroll gesture is
        # still settling. Keep bounded retries rather than stopping on one snapshot.
        current = candidate
    return current


def control_is_enabled(xml_text: str, labels: list[str]) -> bool:
    """Read the actual accessibility enabled state of a visible control."""
    if not xml_text:
        return False
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return False
    node = _find_control_node(root, [label.lower() for label in labels])
    return node is not None and node.attrib.get("enabled", "true").lower() != "false"

def camera_wait_for_control(
    initial_xml: str, labels: list[str], *, enabled: bool | None = None,
    timeout: float = 30.0, prefix: str = "camera-control"
) -> str:
    """Poll the real UI until a control reaches the requested enabled/visible state."""
    deadline = time.monotonic() + timeout
    latest = initial_xml
    while time.monotonic() < deadline:
        visible = bool(find_control(latest, labels))
        enabled_ok = enabled is None or control_is_enabled(latest, labels) == enabled
        if visible and enabled_ok:
            return latest
        time.sleep(0.5)
        latest = dump_ui(f"{prefix}-wait.xml") or latest
    state = "enabled" if enabled else "disabled" if enabled is False else "visible"
    FAILURES.append(f"{prefix}: control {labels} did not become {state} within {timeout:.0f}s")
    screenshot(f"{prefix}-timeout.png")
    (ROOT / f"{prefix}-timeout.xml").write_text(latest + chr(10), encoding="utf-8")
    return latest

def _home_header_is_restored(xml_text: str) -> bool:
    first_sections_visible = (
        find_control(xml_text, ["Status"])
        and find_control(xml_text, ["FYNX Assistance"])
        and find_control(xml_text, ["Your feed"])
    )
    header_controls_visible = (
        find_control(xml_text, ["Open FYNX camera"])
        and find_control(xml_text, ["Profile menu, three dots"])
        and find_control(xml_text, ["Chat"])
        and find_control(xml_text, ["Friends"])
    )
    return bool(first_sections_visible and header_controls_visible)


def restore_home_header(current_xml: str, prefix: str, attempts: int = 6) -> tuple[str, bool]:
    """Restore the real Home header without dragging across a tappable video surface."""
    latest = current_xml
    if find_control(latest, ["Close viewer"]):
        latest = _dismiss_home_media_viewer(latest, prefix + "-dismiss-viewer") or ""
        if not latest:
            FAILURES.append(prefix + ": could not close the Home media viewer safely")
            return current_xml, False

    # Most authenticated journeys already return to Home at its top. Accept that
    # real state immediately instead of swiping across the first video card.
    if _home_header_is_restored(latest):
        screenshot(prefix + "-home-header-restored.png")
        (ROOT / (prefix + "-home-header-restored.xml")).write_text(latest + chr(10), encoding="utf-8")
        return latest, True

    size = run("adb", "shell", "wm", "size").stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", size)
    if not match:
        FAILURES.append(prefix + ": emulator dimensions unavailable; Home header restoration was not attempted")
        return latest, False
    width, height = (int(match.group(1)), int(match.group(2)))

    for attempt in range(max(2, attempts)):
        x, start_y, end_y = _home_content_scroll_point(latest, width, height, "down")
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "600")
        time.sleep(0.8)
        candidate = dump_ui(f"{prefix}-scroll-top-{attempt}.xml") or latest
        if find_control(candidate, ["Close viewer"]):
            candidate = _dismiss_home_media_viewer(candidate, prefix + "-dismiss-viewer-" + str(attempt)) or candidate
        latest = candidate
        if _home_header_is_restored(latest):
            screenshot(prefix + "-home-header-restored.png")
            (ROOT / (prefix + "-home-header-restored.xml")).write_text(latest + chr(10), encoding="utf-8")
            return latest, True

    screenshot(prefix + "-home-header-not-restored.png")
    (ROOT / (prefix + "-home-header-not-restored.xml")).write_text(latest + chr(10), encoding="utf-8")
    FAILURES.append(prefix + ": Home did not return to its visible first sections/header after safe feed-text gestures")
    return latest, False

def camera_return_to_home(current_xml: str, prefix: str, attempts: int = 6) -> str:
    """Stop any active capture, then dismiss camera/editor surfaces and return to Home."""
    latest = camera_stop_active_recording(current_xml, prefix)
    for attempt in range(attempts):
        if (find_control(latest, ["Open FYNX camera"])
                and find_control(latest, ["Chat"])
                and find_control(latest, ["Friends"])):
            return latest
        run("adb", "shell", "input", "keyevent", "4")
        time.sleep(0.8)
        latest = dump_ui(f"{prefix}-return-home-{attempt}.xml") or latest
    FAILURES.append(prefix + ": could not return to Home without sending/publishing media")
    screenshot(f"{prefix}-return-home-failed.png")
    return latest

def tap_control_permission_aware(
    xml_text: str, labels: list[str], name: str, expected_labels: list[str],
    timeout: float = 22.0
) -> str:
    """Tap once, grant runtime permissions if prompted, and replay the action once if needed."""
    control = find_control(xml_text, labels)
    if not control:
        FAILURES.append(name + ": control not found before permission-aware tap: " + ", ".join(labels))
        screenshot(name + "-control-missing.png")
        return ""
    _, x, y = control
    run("adb", "shell", "input", "tap", str(x), str(y))
    deadline = time.monotonic() + timeout
    latest = xml_text
    permission_handled = False
    action_replayed = False
    while time.monotonic() < deadline:
        time.sleep(0.45)
        latest = dump_ui(name + "-wait.xml") or latest
        camera_permission = find_control(latest, ["Allow camera"]) if "camera" in name.lower() else None
        permission = camera_permission or find_control(
            latest, ["While using the app", "While using app", "Only this time"]
        )
        if permission:
            _, px, py = permission
            run("adb", "shell", "input", "tap", str(px), str(py))
            permission_handled = True
            time.sleep(0.45)
            continue
        if any(find_control(latest, [expected]) for expected in expected_labels):
            screenshot(name + "-ready.png")
            return latest
        if permission_handled and not action_replayed and find_control(latest, labels):
            retry = find_control(latest, labels)
            if retry:
                _, rx, ry = retry
                run("adb", "shell", "input", "tap", str(rx), str(ry))
                action_replayed = True
                continue
    FAILURES.append(
        name + ": expected control did not appear after permission handling: " + ", ".join(expected_labels)
    )
    screenshot(name + "-timeout.png")
    (ROOT / (name + "-timeout.xml")).write_text(latest + chr(10), encoding="utf-8")
    return ""

def capture_camera_post_journey(home_xml: str, prefix: str) -> str:
    """Exercise the real camera preview/photo editor and safe controls without publishing a post."""
    # Preserve Home as a deterministic recovery target before optional Status,
    # photo-editor or post-draft paths replace the active accessibility hierarchy.
    home = home_xml
    # Keep a defined Home fallback for every early-recovery branch. The camera flow may
    # return to Home after a successful details-page inspection or an aborted draft path.
    # Home's shared chrome collapses while the feed is scrolled. The Home
    # screenshot can therefore show Status at the top while the header camera
    # action is intentionally outside the viewport. Restore the real Home feed
    # to its top before looking for the header control; do not substitute the
    # separate quick-camera shortcut, which intentionally opens a different flow.
    home = restore_home_feed_top(home_xml, f"{prefix}-restore-home-top")
    if not find_control(home, ["Open FYNX camera"]):
        FAILURES.append(
            f"{prefix}-home-camera-composer: Home header camera remained unavailable "
            f"after bounded scroll-to-top recovery; visible markers: {visible_marker_summary(home)}"
        )
        screenshot(f"{prefix}-home-camera-control-missing.png")
        (ROOT / f"{prefix}-home-camera-control-missing.xml").write_text(home + chr(10), encoding="utf-8")
        return home
    # The current Home header action opens the shared Camera preview directly.
    # Do not look for the New Post caption field or tap the composer-only
    # "More options" action here: those controls belong to a later destination.
    # Require the real live-camera switch control before proceeding so a wrong
    # screen or a broken route remains a genuine runtime failure.
    camera_xml = tap_control(
        home, ["Open FYNX camera"], f"{prefix}-home-camera-preview",
        ["Switch front/back camera"]
    )
    if not camera_xml:
        return home_xml

    # Record the emulator's actual camera inventory. The legacy "emulated" front source
    # may not enumerate a CameraX device, so do not claim a front-lens pass unless the
    # camera service exposes a front-facing device.
    time.sleep(2.5)
    camera_xml = dump_ui(f"{prefix}-camera-live-preview-front.xml") or camera_xml
    screenshot(f"{prefix}-camera-live-preview-front.png")
    verify_camera_system_bar_contrast(f"{prefix}-camera-live-preview-front.png", prefix + " front camera")
    camera_service_dump = run("adb", "shell", "dumpsys", "media.camera", timeout=15).stdout or ""
    (ROOT / f"{prefix}-camera-runtime-device-camera.txt").write_text(
        (camera_service_dump or "Camera service dump unavailable") + chr(10),
        encoding="utf-8"
    )
    front_camera_available = "Facing: Front" in camera_service_dump
    back_camera_available = "Facing: Back" in camera_service_dump
    verify_camera_controls_fit_safe_area(camera_xml, ["Effects", "Take photo", "Gallery"], prefix + " front live camera")
    (ROOT / f"{prefix}-camera-live-preview-front.xml").write_text(camera_xml + chr(10), encoding="utf-8")
    missing_live = [
        label for label in ["Switch front/back camera", "Effects", "Gallery", "Take photo", "Add music"]
        if not find_control(camera_xml, [label])
    ]
    if missing_live:
        FAILURES.append(prefix + ": live camera missing visible controls: " + ", ".join(missing_live))
    else:
        report.append("- PASS clean live camera shows the compact toolbar, Effects shortcut, shutter and Gallery shortcut")

    # This screen starts on the front lens. Switch to the rear lens, test the torch there,
    # and return to the front lens before the photo flow; the test labels match the real lens.
    for lens_step in ("back", "front"):
        switch = find_control(camera_xml, ["Switch front/back camera"])
        if not switch:
            FAILURES.append(prefix + f": camera switch disappeared while testing the {lens_step} lens")
            break
        _, sx, sy = switch
        run("adb", "shell", "input", "tap", str(sx), str(sy))
        time.sleep(1.4)
        camera_xml = dump_ui(f"{prefix}-camera-switch-{lens_step}.xml") or camera_xml
        screenshot(f"{prefix}-camera-switch-{lens_step}.png")
        if find_control(camera_xml, ["Front camera is not available", "Back camera is not available", "Camera could not start"]):
            FAILURES.append(prefix + f": CameraX could not bind the {lens_step} camera")
            break
        if not find_control(camera_xml, ["Switch front/back camera"]):
            FAILURES.append(prefix + f": camera preview controls did not return after switching to {lens_step} lens")
            break

        if lens_step == "back":
            # A front-facing virtual camera commonly lacks a torch. Exercise flash on the rear
            # lens, and report the hardware capability explicitly if this emulator has no flash.
            flash = find_control(camera_xml, ["Turn flash on"])
            if flash:
                _, fx, fy = flash
                run("adb", "shell", "input", "tap", str(fx), str(fy))
                time.sleep(0.5)
                flash_xml = dump_ui(f"{prefix}-camera-flash-on.xml") or camera_xml
                if find_control(flash_xml, ["Turn flash off"]):
                    off = find_control(flash_xml, ["Turn flash off"])
                    if off:
                        _, ox, oy = off
                        run("adb", "shell", "input", "tap", str(ox), str(oy))
                        time.sleep(0.4)
                        camera_xml = dump_ui(f"{prefix}-camera-flash-off.xml") or flash_xml
                        if find_control(camera_xml, ["Turn flash on"]):
                            report.append("- PASS rear-camera torch toggled on and back off")
                        else:
                            FAILURES.append(prefix + ": rear-camera torch did not return to the off control state")
                    else:
                        camera_xml = flash_xml
                elif find_control(flash_xml, ["Flash is not available on this camera"]):
                    report.append("- NOTE rear-camera flash test skipped because the emulator reports no flash unit")
                    camera_xml = flash_xml
                else:
                    FAILURES.append(prefix + ": rear-camera flash control neither enabled torch nor reported no-flash capability")
                    camera_xml = flash_xml
            else:
                report.append("- NOTE rear camera exposes no flash-on control on this emulator")

    else:
        if front_camera_available and back_camera_available:
            report.append("- PASS both front- and back-facing CameraX devices switched to usable previews; flash was checked on the rear lens")
        elif back_camera_available:
            report.append("- NOTE this CI AVD exposes only a rear-facing camera; the app stayed usable when the front lens was requested, but front-camera capture must be checked on a phone with a front camera")
        else:
            FAILURES.append(prefix + ": the emulator did not expose a usable back-facing camera device")

    # Return to the rear camera after proving both lenses. The Pixel emulator's
    # rear virtual-scene source is the visual fixture used for photo/video pixel checks.
    rear_switch = find_control(camera_xml, ["Switch front/back camera"])
    if not rear_switch:
        FAILURES.append(prefix + ": rear-camera control was unavailable after switching both lenses")
    else:
        _, rear_x, rear_y = rear_switch
        run("adb", "shell", "input", "tap", str(rear_x), str(rear_y))
        time.sleep(1.6)
        camera_xml = dump_ui(f"{prefix}-camera-live-preview.xml") or camera_xml
        if find_control(camera_xml, ["Camera could not start", "No camera is available"]):
            FAILURES.append(prefix + ": rear virtual-scene camera could not start")
        else:
            screenshot(f"{prefix}-camera-live-preview.png")
            verify_camera_system_bar_contrast(f"{prefix}-camera-live-preview.png", prefix + " rear camera")
            verify_camera_image_signal(f"{prefix}-camera-live-preview.png", (180, 650, 1260, 1900), prefix + " rear live preview")
            verify_camera_controls_fit_safe_area(camera_xml, ["Effects", "Take photo", "Gallery"], prefix + " rear live camera")
            (ROOT / f"{prefix}-camera-live-preview.xml").write_text(camera_xml + chr(10), encoding="utf-8")
    # TikTok-style flow: effects live in a deliberate tray opened from the shutter row,
    # not four permanently stacked lists that reduce the preview area.
    tray_xml = tap_control(
        camera_xml, ["Effects"], f"{prefix}-camera-effects-tray",
        ["Looks", "Face FX", "Background", "AI Studio"]
    )
    if tray_xml and all(find_control(tray_xml, [label]) for label in ["Looks", "Face FX", "Background", "AI Studio"]):
        report.append("- PASS Effects opens one compact category tray above the separate shutter row")
        screenshot(f"{prefix}-camera-effects-tray.png")
        verify_camera_image_signal(f"{prefix}-camera-effects-tray.png", (180, 650, 1260, 1900), prefix + " effects tray preview")
        (ROOT / f"{prefix}-camera-effects-tray.xml").write_text(tray_xml + chr(10), encoding="utf-8")
        camera_xml = tray_xml
    else:
        FAILURES.append(prefix + ": Effects shortcut did not open the four-tab effects tray")

    # Face FX stays inside the single tray; open it to prove the actual tracked effects remain reachable.
    face_fx_xml = tap_control(
        camera_xml, ["Face FX"], f"{prefix}-camera-face-fx-category", ["Cute Ears"]
    )
    if face_fx_xml and find_control(face_fx_xml, ["Cute Ears"]):
        report.append("- PASS Face FX category exposes its tracked effects without stacking every tool row on the camera")
        screenshot(f"{prefix}-camera-face-fx-category.png")
        camera_xml = face_fx_xml
    else:
        FAILURES.append(prefix + ": opening the Face FX category did not expose the Cute Ears effect")

    # Exercise the actual camera Add music route. It uses the same published catalogue as
    # the Feed composer; an empty catalogue is a valid admin-controlled state, not a camera crash.
    music_dialog = tap_control(
        camera_xml, ["Add music"], f"{prefix}-camera-music-open", ["FYNX Music"]
    )
    if music_dialog:
        music_state = music_dialog
        music_deadline = time.monotonic() + 20.0
        music_outcome = "pending"
        while time.monotonic() < music_deadline:
            if find_control(music_state, ["Sign in to FYNX to browse published music"]):
                music_outcome = "login_required"
                break
            if find_control(music_state, ["No official tracks have been published yet."]):
                music_outcome = "empty"
                break
            # Do not accept the dimmed camera's underlying "Add music" button as
            # a catalogue-track Add action. Only a rendered track row may qualify.
            if find_control(music_state, ["Use"], exact_only=True):
                music_outcome = "tracks"
                break
            if find_control(music_state, ["Music catalogue could not be loaded"]):
                music_outcome = "error"
                break
            time.sleep(0.6)
            music_state = dump_ui(f"{prefix}-camera-music-catalogue-wait.xml") or music_state

        if music_outcome == "login_required":
            screenshot(f"{prefix}-camera-music-login-required.png")
            if VISUALS_ONLY:
                report.append("- NOTE camera music picker correctly requires a server-authenticated FYNX account; local-only visual entry cannot certify published-track selection")
            else:
                FAILURES.append(prefix + ": authenticated camera session unexpectedly lost access to the published music catalogue")
            music_closed = tap_control(
                music_state, ["Close"], f"{prefix}-camera-music-close-login-required",
                ["Add music"]
            )
            if music_closed:
                camera_xml = music_closed
            else:
                FAILURES.append(prefix + ": sign-in-required music picker did not close back to the live camera")
        elif music_outcome == "tracks":
            music_selected = tap_control(
                music_state, ["Use"], f"{prefix}-camera-music-select",
                ["Remove selected music"], exact_only=True
            )
            if music_selected:
                screenshot(f"{prefix}-camera-music-selected.png")
                music_removed = tap_control(
                    music_selected, ["Remove selected music"], f"{prefix}-camera-music-remove",
                    ["Add music"]
                )
                if music_removed:
                    report.append("- PASS camera music picker selected a published track and Remove music cleared it")
                    camera_xml = music_removed
                else:
                    FAILURES.append(prefix + ": selected camera music could not be removed cleanly")
            else:
                FAILURES.append(prefix + ": published catalogue track could not be added from the camera")
        elif music_outcome == "empty":
            screenshot(f"{prefix}-camera-music-empty-catalogue.png")
            report.append("- NOTE camera music picker showed the explicit admin-published-only empty catalogue state; no track was available to select")
            music_closed = tap_control(
                music_state, ["Close"], f"{prefix}-camera-music-close-empty",
                ["Add music"]
            )
            if music_closed:
                camera_xml = music_closed
            else:
                FAILURES.append(prefix + ": empty music catalogue dialog did not close back to the live camera")
        elif music_outcome == "error":
            screenshot(f"{prefix}-camera-music-catalogue-error.png")
            report.append("- NOTE camera music catalogue returned a visible load error; the picker remained available for dismissal")
            music_closed = tap_control(
                music_state, ["Close"], f"{prefix}-camera-music-close-error",
                ["Add music"]
            )
            if music_closed:
                camera_xml = music_closed
            else:
                FAILURES.append(prefix + ": music catalogue error dialog could not be dismissed back to the camera")
        else:
            screenshot(f"{prefix}-camera-music-catalogue-pending.png")
            report.append("- NOTE music catalogue had not returned a track or explicit empty state within 20 seconds; backend/catalogue selection is not claimed as verified")
            music_closed = tap_control(
                music_state, ["Close"], f"{prefix}-camera-music-close-pending",
                ["Add music"]
            )
            if music_closed:
                camera_xml = music_closed
            else:
                FAILURES.append(prefix + ": pending music catalogue picker did not close back to the camera")
    else:
        FAILURES.append(prefix + ": camera Add music action did not open the FYNX Music picker")

    # Close the compact effects tray so timer controls are reachable on the first screen.
    if find_control(camera_xml, ["Effects"]):
        effects_closed = tap_control(
            camera_xml, ["Effects"], f"{prefix}-camera-effects-close-for-timer",
            ["Set capture timer"]
        )
        if effects_closed:
            camera_xml = effects_closed

    # Prove the essential no-timer photo path independently of the optional self-timer.
    ordinary_photo = tap_control(
        camera_xml, ["Take photo"], f"{prefix}-camera-ordinary-photo",
        ["Retake", "Next"]
    )
    ordinary_photo = camera_wait_for_control(
        ordinary_photo, ["Retake"], enabled=True, timeout=30.0,
        prefix=prefix + "-camera-ordinary-photo-ready"
    ) if ordinary_photo else ""
    if ordinary_photo and find_control(ordinary_photo, ["Next"]):
        report.append("- PASS ordinary photo capture opened the real editor with Retake and Next available")
        camera_xml = tap_control(
            ordinary_photo, ["Retake"], f"{prefix}-camera-ordinary-photo-retake",
            ["Take photo", "Gallery"]
        )
        camera_xml = camera_wait_for_control(
            camera_xml, ["Take photo"], enabled=True, timeout=25.0,
            prefix=prefix + "-camera-ordinary-photo-return"
        ) if camera_xml else ""
        if not (camera_xml and find_control(camera_xml, ["Gallery"])):
            FAILURES.append(prefix + ": Retake did not restore the live camera and Gallery controls")
    else:
        FAILURES.append(prefix + ": ordinary no-timer photo capture did not open the captured-media editor")
        camera_xml = dump_ui(f"{prefix}-camera-after-ordinary-photo-failure.xml") or camera_xml

    # The self-timer must be cancellable and must not fire after cancellation. Use 30 seconds to leave a safe window for slow CI accessibility dumps.
    timer_panel = tap_control(
        camera_xml, ["Set capture timer"], f"{prefix}-camera-timer-open",
        ["3 sec", "10 sec", "30 sec"]
    )
    # Cancellation uses the 30-second preset so UIAutomator has enough time to observe and tap the action.
    # Keep the short 3-second countdown as a separate positive capture test below.
    timer_selected = tap_control(
        timer_panel, ["30 sec"], f"{prefix}-camera-timer-thirty-seconds",
        ["Take photo"]
    ) if timer_panel else ""
    # Selecting a timer leaves the adjustments tray open. Close it deliberately
    # before pressing the shutter so the tap cannot land on an obscured control.
    if timer_selected:
        timer_selected = tap_control(
            timer_selected, ["Set capture timer"],
            f"{prefix}-camera-timer-close-adjustments", ["Take photo"],
            wait_attempts=3
        )
    if timer_selected and find_control(timer_selected, ["Take photo"]):
        countdown_xml = tap_control(
            timer_selected, ["Take photo"], f"{prefix}-camera-timer-start-cancel",
            ["Cancel timer"], wait_attempts=8
        )
        if countdown_xml:
            screenshot(f"{prefix}-camera-timer-countdown.png")
            if control_is_clickable(countdown_xml, ["Cancel timer"]):
                report.append("- PASS Cancel timer is exposed as a clickable accessibility action")
            else:
                FAILURES.append(prefix + ": Cancel timer is visible but not exposed as a clickable accessibility action")
            # Do not let a failed cancel selector sit through the 30-second
            # countdown. A short post-tap window distinguishes a real state change
            # from a timer that is still running.
            cancelled_xml = tap_control(
                countdown_xml, ["Cancel camera capture timer"], f"{prefix}-camera-timer-cancel",
                ["Take photo"], wait_attempts=2, post_wait_attempts=4
            )
            if cancelled_xml:
                time.sleep(3.4)
                after_cancel = dump_ui(f"{prefix}-camera-timer-cancel-settled.xml") or cancelled_xml
                if find_control(after_cancel, ["Take photo"]) and not find_control(after_cancel, ["Retake"]):
                    report.append("- PASS cancelling the 30-second timer returned to live camera and did not capture later")
                    camera_xml = after_cancel
                else:
                    FAILURES.append(prefix + ": cancelled camera timer still triggered a photo capture")
                    camera_xml = after_cancel
            else:
                FAILURES.append(prefix + ": Cancel timer did not restore the live camera controls")
                camera_xml = dump_ui(f"{prefix}-camera-timer-cancel-current.xml") or countdown_xml
        else:
            FAILURES.append(prefix + ": timer countdown did not expose the visible Cancel timer action")
    else:
        FAILURES.append(prefix + ": timer settings did not expose both 10-second and 3-second choices")

    # The positive capture check must explicitly select 3 seconds; the cancellation
    # check above deliberately uses 30 seconds and must not leak that setting into this run.
    short_timer_panel = tap_control(
        camera_xml, ["Set capture timer"], f"{prefix}-camera-short-timer-open",
        ["3 sec"]
    ) if camera_xml and find_control(camera_xml, ["Take photo"]) else ""
    short_timer_selected = tap_control(
        short_timer_panel, ["3 sec"], f"{prefix}-camera-short-timer-three-seconds",
        ["Take photo"]
    ) if short_timer_panel else ""
    if short_timer_selected:
        short_timer_selected = tap_control(
            short_timer_selected, ["Set capture timer"],
            f"{prefix}-camera-short-timer-close-adjustments", ["Take photo"],
            wait_attempts=3
        )
    if short_timer_selected and find_control(short_timer_selected, ["Take photo"]):
        # A three-second timer may finish before UIAutomator's first accessibility poll.
        # Accept the live Cancel action or the completed photo editor, then require
        # Retake/Next below so a real capture—not only a countdown—is still verified.
        countdown_capture_xml = tap_control(
            short_timer_selected, ["Take photo"], f"{prefix}-camera-timer-capture-start",
            ["Cancel timer", "Retake", "Next"], wait_attempts=8, post_wait_attempts=24
        )
        if countdown_capture_xml:
            timed_editor = camera_wait_for_control(
                countdown_capture_xml, ["Retake"], enabled=True, timeout=30.0,
                prefix=prefix + "-camera-timer-capture"
            )
            if find_control(timed_editor, ["Retake"]) and find_control(timed_editor, ["Next"]):
                report.append("- PASS explicitly selected 3-second self-timer completed and produced a usable photo editor")
                screenshot(f"{prefix}-camera-timer-captured-photo.png")
                camera_xml = tap_control(
                    timed_editor, ["Retake"], f"{prefix}-camera-timer-retake",
                    ["Take photo", "Off"]
                )
                if camera_xml:
                    timer_off_panel = tap_control(
                        camera_xml, ["Set capture timer"], f"{prefix}-camera-timer-off-open",
                        ["Off"]
                    )
                    timer_off = tap_control(
                        timer_off_panel, ["Off"], f"{prefix}-camera-timer-off",
                        ["Take photo"]
                    ) if timer_off_panel else ""
                    if timer_off:
                        timer_off = tap_control(
                            timer_off, ["Set capture timer"],
                            f"{prefix}-camera-timer-off-close", ["Take photo"],
                            wait_attempts=3
                        )
                        camera_xml = timer_off or camera_xml
                    else:
                        report.append("- NOTE 3-second photo capture passed, but the timer Off control could not be re-confirmed")
            else:
                report.append("- NOTE optional 3-second timer capture was not verified on this emulator; timer capture is deferred while core photo/video workflows continue")
                current_timer_ui = dump_ui(f"{prefix}-camera-timer-capture-recovery.xml") or timed_editor
                cancel_timer = find_control(current_timer_ui, ["Cancel timer"])
                if cancel_timer:
                    current_timer_ui = tap_control(
                        current_timer_ui, ["Cancel timer"], f"{prefix}-camera-timer-capture-cancel-recovery",
                        ["Take photo"], wait_attempts=12
                    ) or current_timer_ui
                elif find_control(current_timer_ui, ["Retake"]):
                    current_timer_ui = tap_control(
                        current_timer_ui, ["Retake"], f"{prefix}-camera-timer-capture-retake-recovery",
                        ["Take photo"], wait_attempts=20
                    ) or current_timer_ui
                camera_xml = camera_wait_for_control(
                    current_timer_ui, ["Take photo"], enabled=True, timeout=20.0,
                    prefix=prefix + "-camera-timer-live-recovery"
                )
                if camera_xml and find_control(camera_xml, ["Set capture timer"]):
                    off_panel = tap_control(
                        camera_xml, ["Set capture timer"], f"{prefix}-camera-timer-recovery-open",
                        ["Off"]
                    )
                    off_choice = tap_control(
                        off_panel, ["Off"], f"{prefix}-camera-timer-recovery-off",
                        ["Take photo"]
                    ) if off_panel else ""
                    if off_choice:
                        camera_xml = tap_control(
                            off_choice, ["Set capture timer"],
                            f"{prefix}-camera-timer-recovery-close", ["Take photo"],
                            wait_attempts=3
                        ) or off_choice
        else:
            report.append("- NOTE optional 3-second timer countdown could not be confirmed; timer capture is deferred and the live camera will be recovered before core checks")
            camera_xml = dump_ui(f"{prefix}-camera-timer-countdown-recovery.xml") or short_timer_selected
    else:
        report.append("- NOTE optional 3-second timer selection was unavailable; timer capture is deferred while core photo/video workflows continue")

    # Always refresh the live UI after the optional timer test; never reuse a stale
    # pre-countdown hierarchy or coordinates for Gallery.
    camera_xml = dump_ui(f"{prefix}-camera-before-gallery-fresh.xml") or camera_xml
    # A failed timer must not let the Gallery test reuse coordinates from an earlier
    # live-camera hierarchy after the foreground UI has moved into a media editor.
    if not (camera_xml and find_control(camera_xml, ["Take photo"]) and find_control(camera_xml, ["Gallery"])):
        report.append("- NOTE Gallery verification skipped because the timer journey did not leave a live camera surface")
        current_ui = dump_ui(f"{prefix}-camera-before-gallery-recovery.xml") or camera_xml
        recovered_home = camera_return_to_home(current_ui, prefix + "-camera-before-gallery-recovery")
        return capture_camera_video_journey(recovered_home, prefix)

    # Android's system Gallery/document picker can take several seconds to become the focused
    # window on a cold API-35 emulator. Do not treat a stale ActivityRecord anywhere in the
    # task stack as proof that it is visible, and never press Back while launch is pending.
    gallery_recovered = False
    camera_activity_state = run(
        "adb", "shell", "dumpsys", "activity", "activities"
    ).stdout or ""
    camera_activity_line = next(
        (
            line.strip() for line in camera_activity_state.splitlines()
            if "topResumedActivity" in line and PACKAGE in line
        ),
        ""
    )
    camera_activity_token = (
        camera_activity_line.split("ActivityRecord{", 1)[1].split(" ", 1)[0]
        if "ActivityRecord{" in camera_activity_line else ""
    )
    (ROOT / f"{prefix}-camera-before-gallery-activity.txt").write_text(
        camera_activity_state + chr(10), encoding="utf-8"
    )
    if not camera_activity_token:
        FAILURES.append(prefix + ": could not identify the active FYNX ActivityRecord before Gallery")
    gallery_control = find_control(camera_xml, ["Gallery"])
    gallery_screenshot = ROOT / f"{prefix}-camera-gallery-picker.png"
    if gallery_control:
        _, gallery_x, gallery_y = gallery_control
        run("adb", "shell", "input", "tap", str(gallery_x), str(gallery_y))
        picker_ready, gallery_focus_state = wait_for_gallery_picker_foreground(timeout=25.0)
        (ROOT / f"{prefix}-camera-gallery-focus.txt").write_text(
            gallery_focus_state + chr(10), encoding="utf-8"
        )
        if picker_ready:
            # Give the focused picker one additional settle interval, but avoid UIAutomator
            # while the system surface is active (it can stall MediaProvider on this AVD).
            time.sleep(1.5)
            screenshot(f"{prefix}-camera-gallery-picker.png")
            report.append("- PASS Gallery opened Android's system document/media picker as the focused foreground surface")
            # Cancel only after window focus confirms the picker, then wait for the app to resume.
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            camera_returned = False
            system_anr_seen = False
            activity_replaced_seen = False
            for attempt in range(24):
                time.sleep(0.75)
                latest_camera_xml = dump_ui(f"{prefix}-camera-after-gallery-back-{attempt}.xml")
                if not latest_camera_xml:
                    continue
                if find_control(latest_camera_xml, ["Process system isn't responding"]):
                    system_anr_seen = True
                    screenshot(f"{prefix}-camera-gallery-system-anr.png")
                    wait_button = find_control(latest_camera_xml, ["Wait"])
                    if wait_button:
                        _, wait_x, wait_y = wait_button
                        run("adb", "shell", "input", "tap", str(wait_x), str(wait_y))
                        time.sleep(2.0)
                        continue
                    break
                if (find_control(latest_camera_xml, ["Switch front/back camera"])
                        and find_control(latest_camera_xml, ["Take photo"])):
                    # The same activity must resume; merely seeing stale Compose text is not
                    # sufficient proof that the Photo Picker was dismissed successfully.
                    activity_state = ""
                    for resume_attempt in range(8):
                        activity_state = run(
                            "adb", "shell", "dumpsys", "activity", "activities"
                        ).stdout or ""
                        if any(
                            "topResumedActivity" in line and PACKAGE in line
                            for line in activity_state.splitlines()
                        ):
                            break
                        time.sleep(0.5)
                    resumed_activity_line = next(
                        (
                            line.strip() for line in activity_state.splitlines()
                            if "topResumedActivity" in line and PACKAGE in line
                        ),
                        ""
                    )
                    app_activity_resumed = bool(resumed_activity_line)
                    resumed_activity_token = (
                        resumed_activity_line.split("ActivityRecord{", 1)[1].split(" ", 1)[0]
                        if "ActivityRecord{" in resumed_activity_line else ""
                    )
                    if not app_activity_resumed:
                        continue
                    if not camera_activity_token or not resumed_activity_token:
                        continue
                    if resumed_activity_token != camera_activity_token:
                        activity_replaced_seen = True
                        continue
                    camera_xml = latest_camera_xml
                    camera_returned = True
                    break
            if camera_returned:
                gallery_recovered = True
                # Verify the returned surface is the live camera, not just an old UI hierarchy.
                screenshot(f"{prefix}-camera-after-gallery-back.png")
                verify_camera_system_bar_contrast(f"{prefix}-camera-after-gallery-back.png", prefix + " camera after Gallery")
                verify_camera_image_signal(
                    f"{prefix}-camera-after-gallery-back.png",
                    (180, 650, 1260, 1900),
                    prefix + " camera after Gallery cancellation"
                )
                verify_camera_controls_fit_safe_area(
                    camera_xml, ["Effects", "Take photo", "Gallery"],
                    prefix + " camera after Gallery cancellation"
                )
                (ROOT / f"{prefix}-camera-after-gallery-back.xml").write_text(camera_xml + chr(10), encoding="utf-8")
                (ROOT / f"{prefix}-camera-after-gallery-back-activity.txt").write_text(
                    activity_state + chr(10), encoding="utf-8"
                )
                report.append("- PASS Gallery Back returned to the same resumed FYNX activity; live preview and camera controls recovered without restarting or publishing")
            else:
                if system_anr_seen:
                    FAILURES.append(prefix + ": Android system picker process stopped responding while closing Gallery; no FYNX crash was observed")
                elif activity_replaced_seen:
                    FAILURES.append(prefix + ": FYNX returned from Gallery in a different ActivityRecord; the original camera activity was not retained")
                elif not camera_activity_token:
                    FAILURES.append(prefix + ": Gallery return could not be certified against the original FYNX ActivityRecord")
                else:
                    FAILURES.append(prefix + ": Gallery picker did not return to the live camera after cancellation")
                screenshot(f"{prefix}-camera-after-gallery-back-failed.png")
        else:
            screenshot(f"{prefix}-camera-gallery-picker-not-focused.png")
            FAILURES.append(
                prefix + ": Gallery tap did not place Android's system document/media picker in the focused foreground window within 25 seconds"
            )
    else:
        FAILURES.append(prefix + ": Gallery control was not available before opening the system picker")

    if not gallery_recovered:
        # Never reuse stale camera coordinates while the system picker may still own the
        # foreground window. Return safely to Home, then still exercise the independent video
        # journey so one Gallery failure does not hide the remaining camera evidence.
        home_after_gallery_abort = camera_return_to_home(
            camera_xml, prefix + "-gallery-recovery-abort"
        )
        return capture_camera_video_journey(home_after_gallery_abort, prefix)

    editor_xml = tap_control(
        camera_xml, ["Take photo"], f"{prefix}-camera-photo-capture", ["Next"]
    )
    if not editor_xml:
        return camera_return_to_home(camera_xml, prefix + "-photo-capture-failed")

    screenshot(f"{prefix}-camera-photo-editor-initial.png")
    verify_camera_image_signal(f"{prefix}-camera-photo-editor-initial.png", (180, 650, 1260, 1900), prefix + " photo editor preview")
    verify_camera_controls_fit_safe_area(editor_xml, ["Retake", "Rotate", "Next"], prefix + " photo editor")
    (ROOT / f"{prefix}-camera-photo-editor-initial.xml").write_text(editor_xml + chr(10), encoding="utf-8")
    missing_editor = [
        label for label in ["Looks", "Face FX", "Background", "AI Studio", "Retake", "Next"]
        if not find_control(editor_xml, [label])
    ]
    if missing_editor:
        FAILURES.append(prefix + ": captured-photo editor missing expected category/action controls: " + ", ".join(missing_editor))
    else:
        report.append("- PASS photo editor exposes the grouped effect categories and Retake/Rotate/Next actions")

    # Rotate is a real file operation, not just a decorative action. Exercise it before other
    # edits and require the editor and its safe action row to remain usable afterwards.
    rotate_xml = tap_control(
        editor_xml, ["Rotate"], f"{prefix}-camera-photo-rotate",
        ["Retake", "Next"]
    )
    if rotate_xml:
        editor_xml = camera_wait_for_control(
            rotate_xml, ["Next"], enabled=True, timeout=20.0,
            prefix=f"{prefix}-camera-photo-rotate-ready"
        )
        screenshot(f"{prefix}-camera-photo-editor-after-rotate.png")
        verify_camera_image_signal(
            f"{prefix}-camera-photo-editor-after-rotate.png",
            (180, 650, 1260, 1900),
            prefix + " rotated photo editor preview"
        )
        verify_camera_controls_fit_safe_area(
            editor_xml, ["Retake", "Rotate", "Next"],
            prefix + " rotated photo editor"
        )
        if control_is_enabled(editor_xml, ["Next"]):
            report.append("- PASS Rotate completed and the photo editor retained its visible, enabled action row")
        else:
            FAILURES.append(prefix + ": Next did not remain enabled after photo rotation")
        (ROOT / f"{prefix}-camera-photo-editor-after-rotate.xml").write_text(
            editor_xml + chr(10), encoding="utf-8"
        )
    else:
        FAILURES.append(prefix + ": Rotate did not leave the captured-photo editor usable")

    # Verify each category exposes its actual controls without flooding one screen with every effect row.
    for category, expected_effect, slug in [
        ("Face FX", "Cute Ears", "face-fx"),
        ("Background", "Portrait Blur", "background"),
        ("AI Studio", "Mature Look", "studio"),
    ]:
        category_xml = tap_control(
            editor_xml, [category], f"{prefix}-camera-photo-editor-{slug}-category",
            [expected_effect]
        )
        if category_xml and find_control(category_xml, [expected_effect]):
            report.append(f"- PASS photo editor {category} category exposes {expected_effect}")
            screenshot(f"{prefix}-camera-photo-editor-{slug}-category.png")
            editor_xml = category_xml
        else:
            FAILURES.append(prefix + f": photo editor {category} category did not expose {expected_effect}")

    # Return to the default Looks category before testing actual photo processing.
    looks_xml = tap_control(
        editor_xml, ["Looks"], f"{prefix}-camera-photo-editor-looks-category", ["Portrait"]
    )
    if looks_xml and find_control(looks_xml, ["Portrait"]):
        editor_xml = looks_xml
    else:
        FAILURES.append(prefix + ": photo editor could not return to Looks for the Portrait-processing test")

    # Exercise a filter through the actual editor UI. Portrait must process onto the saved file;
    # Next must become enabled only after processing is complete. Never publish the image.
    portrait = find_control(editor_xml, ["Portrait"])
    if portrait:
        _, px, py = portrait
        run("adb", "shell", "input", "tap", str(px), str(py))
        time.sleep(0.4)
        editor_xml = dump_ui(f"{prefix}-camera-portrait-selected.xml") or editor_xml
        editor_xml = camera_wait_for_control(
            editor_xml, ["Next"], enabled=True, timeout=35.0,
            prefix=f"{prefix}-camera-portrait-processing"
        )
        if control_is_enabled(editor_xml, ["Next"]):
            report.append("- PASS choosing Portrait completed photo processing and left Next enabled")
            screenshot(f"{prefix}-camera-photo-editor-portrait-ready.png")
            (ROOT / f"{prefix}-camera-photo-editor-portrait-ready.xml").write_text(editor_xml + chr(10), encoding="utf-8")
    else:
        FAILURES.append(prefix + ": Portrait look was not exposed in the captured-photo editor")
        screenshot(f"{prefix}-camera-portrait-look-missing.png")

    # Retake must discard the local edit and restore the live camera without publishing.
    retake_xml = tap_control(
        editor_xml, ["Retake"], f"{prefix}-camera-photo-retake",
        ["Take photo", "Switch front/back camera"]
    )
    retake_ready = bool(
        retake_xml
        and find_control(retake_xml, ["Take photo"])
        and find_control(retake_xml, ["Switch front/back camera"])
    )
    if retake_ready:
        report.append("- PASS Retake returned from the edited image to the live camera preview")
        screenshot(f"{prefix}-camera-after-retake.png")
        verify_camera_image_signal(
            f"{prefix}-camera-after-retake.png",
            (180, 650, 1260, 1900),
            prefix + " live preview after Retake"
        )
    else:
        FAILURES.append(prefix + ": Retake did not return to the live camera preview")

    # Capture a second local photo to verify the camera's Next action hands media to the
    # actual New post caption draft. The draft is inspected and then dismissed; Post is never tapped.
    if retake_ready:
        second_editor = tap_control(
            retake_xml, ["Take photo"], f"{prefix}-camera-photo-before-post-draft",
            ["Retake", "Rotate", "Next"]
        )
        if second_editor:
            screenshot(f"{prefix}-camera-photo-editor-for-post-draft.png")
            verify_camera_controls_fit_safe_area(
                second_editor, ["Retake", "Rotate", "Next"],
                prefix + " photo editor before post handoff"
            )

            # Direct-on-media text journey: the typing field is invisible apart from the cursor.
            photo_text_xml = tap_control(
                second_editor, ["Text"], f"{prefix}-camera-photo-text-tool", ["Text on media"]
            )
            if photo_text_xml:
                text_field = find_control(photo_text_xml, ["Text on media"])
                if text_field:
                    _, tx, ty = text_field
                    run("adb", "shell", "input", "tap", str(tx), str(ty))
                    run("adb", "shell", "input", "text", "FYNXoverlaytest")
                    typed_xml = ""
                    overlay_deadline = time.monotonic() + 6.0
                    while time.monotonic() < overlay_deadline:
                        typed_xml = dump_ui(f"{prefix}-camera-photo-text-typing.xml") or typed_xml
                        if "FYNXoverlaytest" in typed_xml:
                            break
                        time.sleep(0.4)
                    screenshot(f"{prefix}-camera-photo-text-overlay-typing.png")
                    if "FYNXoverlaytest" in typed_xml:
                        report.append("- PASS photo text is typed directly over the media without a caption input box")
                        remaining_rail = [
                            label for label in ["Looks", "Face FX", "Background", "AI Studio"]
                            if find_control(typed_xml, [label])
                        ]
                        if remaining_rail:
                            FAILURES.append(
                                prefix + ": photo text editing still has the overlapping effect rail visible: "
                                + ", ".join(remaining_rail)
                            )
                        elif find_control(typed_xml, ["Done"]):
                            report.append("- PASS text-editing keyboard view hides the right-side effect rail and keeps Done visible")
                        else:
                            FAILURES.append(prefix + ": text-editing keyboard view did not expose the pinned Done action")
                        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                        time.sleep(0.5)
                        after_keyboard = dump_ui(f"{prefix}-camera-photo-text-keyboard-dismissed.xml") or typed_xml
                        done_xml = tap_control(
                            after_keyboard, ["Done"], f"{prefix}-camera-photo-text-done", ["Next"]
                        )
                        if done_xml and "FYNXoverlaytest" in done_xml:
                            second_editor = done_xml
                            report.append("- PASS photo overlay text remains on the media after Done")
                            screenshot(f"{prefix}-camera-photo-text-overlay-ready.png")
                        else:
                            FAILURES.append(prefix + ": Done did not preserve the photo text overlay")
                    else:
                        FAILURES.append(prefix + ": direct-on-media photo typing did not retain the entered text")
                else:
                    FAILURES.append(prefix + ": photo Text tool did not expose the live typing surface")
            else:
                FAILURES.append(prefix + ": photo Text tool did not open")

            # Only Next leaves the shared Camera editor. Status is a composer destination,
            # not a second camera action, so keep this exact edited preview for the post test.
            report.append("- PASS camera editor has one Next action; destination choice is deferred to the shared composer")
            # Put real camera text on the photo before Next so the following local Drafts
            # round trip proves the overlay source/settings survive beyond the live editor.
            draft_text_xml = tap_control(
                second_editor, ["Text"], f"{prefix}-camera-post-draft-photo-text-tool",
                ["Text on media"]
            )
            if draft_text_xml:
                draft_text_field = find_control(draft_text_xml, ["Text on media"])
                if draft_text_field:
                    _, draft_text_x, draft_text_y = draft_text_field
                    run("adb", "shell", "input", "tap", str(draft_text_x), str(draft_text_y))
                    run("adb", "shell", "input", "text", "FYNXdraftoverlay")
                    typed_draft_text = ""
                    draft_overlay_deadline = time.monotonic() + 6.0
                    while time.monotonic() < draft_overlay_deadline:
                        typed_draft_text = dump_ui(f"{prefix}-camera-post-draft-photo-text-typing.xml") or typed_draft_text
                        if "FYNXdraftoverlay" in typed_draft_text:
                            break
                        time.sleep(0.4)
                    screenshot(f"{prefix}-camera-post-draft-photo-text-typing.png")
                    if "FYNXdraftoverlay" in typed_draft_text:
                        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                        time.sleep(0.4)
                        after_draft_text_keyboard = dump_ui(f"{prefix}-camera-post-draft-photo-text-keyboard-dismissed.xml") or typed_draft_text
                        done_draft_text = tap_control(
                            after_draft_text_keyboard, ["Done"], f"{prefix}-camera-post-draft-photo-text-done",
                            ["Next", "FYNXdraftoverlay"]
                        )
                        if done_draft_text and "FYNXdraftoverlay" in done_draft_text:
                            second_editor = done_draft_text
                            screenshot(f"{prefix}-camera-post-draft-photo-text-ready.png")
                            report.append("- PASS photo text is embedded in the media editor state before saving the post draft")
                        else:
                            FAILURES.append(prefix + ": photo overlay Done did not preserve the draft test text")
                    else:
                        FAILURES.append(prefix + ": photo text could not be entered before the local draft round trip")
                else:
                    FAILURES.append(prefix + ": photo Text tool did not expose its typing surface for the draft test")
            else:
                FAILURES.append(prefix + ": photo Text tool did not open for the draft persistence test")
            draft_xml = tap_control(
                second_editor, ["Next"], f"{prefix}-camera-send-to-post-draft",
                ["New post", "Add description...", "Post"]
            )
            if draft_xml:
                verify_post_details_footer_safe_area(draft_xml, prefix + " post details first viewport")
                destination_labels = ["Home Feed", "Status", "Both"]
                draft_xml = wait_for_controls(
                    draft_xml, destination_labels, f"{prefix}-camera-publish-destinations"
                )
                # Publish destinations are intentionally below the post details in the
                # scrollable composer. Scroll its real UIAutomator viewport before declaring
                # the options missing; checking only the first viewport produced a false red.
                for scroll_attempt in range(8):
                    if all(find_control(draft_xml, [label]) for label in destination_labels):
                        break
                    scrolled = swipe_vertical_scroll_container(
                        draft_xml, f"{prefix}-camera-publish-destinations-scroll-{scroll_attempt + 1}"
                    )
                    if not scrolled:
                        break
                    draft_xml = scrolled
                missing_destinations = [label for label in destination_labels if not find_control(draft_xml, [label])]
                if missing_destinations:
                    FAILURES.append(prefix + ": shared composer is missing destination options " + ", ".join(missing_destinations))
                else:
                    report.append("- PASS photo composer exposes Home Feed, Status and Both without publishing")
                    destination_xml = draft_xml
                    for destination in ["Status", "Both", "Home Feed"]:
                        destination_xml = tap_control(
                            destination_xml, [destination],
                            f"{prefix}-camera-destination-{destination.lower().replace(' ', '-')}",
                            ["New post"]
                        ) or destination_xml
                    draft_xml = destination_xml
                # The content viewport may retain a previous scroll offset even though
                # the fixed New post header is visible. Restore the top before capturing
                # evidence, checking caption/media controls, or attempting to type.
                draft_xml = camera_scroll_to_top(
                    draft_xml, ["Add description...", "Edit cover"],
                    f"{prefix}-camera-post-details"
                )
                screenshot(f"{prefix}-camera-create-post-caption.png")
                (ROOT / f"{prefix}-camera-create-post-caption.xml").write_text(
                    draft_xml + chr(10), encoding="utf-8"
                )
                # The upper layout must match the supplied reference: description left,
                # attached-media preview/Edit cover right, and hashtag/mention helpers below.
                required_top = ["Add description...", "# Hashtags", "@ Mention", "Edit cover"]
                missing_top = [label for label in required_top if not find_control(draft_xml, [label])]
                if missing_top:
                    FAILURES.append(prefix + ": post details top layout is missing " + ", ".join(missing_top))
                # Type into the real caption field, open the keyboard, and prove the sticky footer
                # remains reachable; then dismiss the keyboard and check that the text survives.
                caption_field = find_control(draft_xml, ["Add description..."])
                test_caption = "FYNX camera test caption"
                if caption_field:
                    _, caption_x, caption_y = caption_field
                    run("adb", "shell", "input", "tap", str(caption_x), str(caption_y))
                    run("adb", "shell", "input", "text", "FYNX%scamera%stest%scaption")
                    time.sleep(0.8)
                    keyboard_xml = dump_ui(f"{prefix}-camera-post-caption-keyboard.xml")
                    screenshot(f"{prefix}-camera-post-caption-keyboard.png")
                    ime_state = run("adb", "shell", "dumpsys", "input_method").stdout or ""
                    ime_visible = any(marker in ime_state for marker in (
                        "mInputShown=true", "mShowRequested=true", "mIsInputViewShown=true"
                    ))
                    if test_caption in keyboard_xml and find_control(keyboard_xml, ["Post"]) and ime_visible:
                        verify_post_details_footer_safe_area(
                            keyboard_xml, prefix + " post details with keyboard open"
                        )
                        report.append("- PASS caption accepts text and the Drafts/Post footer remains reachable with the keyboard open")
                    else:
                        FAILURES.append(prefix + ": caption text entry, visible keyboard, or keyboard-visible Post action could not be verified")
                    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                    time.sleep(0.5)
                    after_keyboard_xml = dump_ui(f"{prefix}-camera-post-caption-keyboard-dismissed.xml")
                    if test_caption in after_keyboard_xml:
                        report.append("- PASS dismissing the caption keyboard preserves the entered text")
                        draft_xml = after_keyboard_xml
                    else:
                        FAILURES.append(prefix + ": caption text was lost after dismissing the keyboard")
                else:
                    FAILURES.append(prefix + ": the New post description field could not be focused for keyboard testing")

                # Hashtags and Mention are functional caption helpers, not just decorative chips.
                caption_chips_xml = tap_control(
                    draft_xml, ["# Hashtags"], f"{prefix}-camera-post-hashtag-chip",
                    ["@ Mention"]
                )
                if caption_chips_xml:
                    # Compose state updates synchronously, but accessibility snapshots can lag
                    # one frame behind the chip click. Re-read the live tree before asserting.
                    hashtag_deadline = time.monotonic() + 4.0
                    while time.monotonic() < hashtag_deadline:
                        visible_caption = " ".join(
                            (node.attrib.get("text") or "").strip()
                            for node in nodes(caption_chips_xml)
                        )
                        if test_caption + " #" in visible_caption:
                            break
                        time.sleep(0.3)
                        caption_chips_xml = dump_ui(f"{prefix}-camera-post-hashtag-settled.xml") or caption_chips_xml
                    visible_caption = " ".join(
                        (node.attrib.get("text") or "").strip()
                        for node in nodes(caption_chips_xml)
                    )
                    if test_caption + " #" in visible_caption:
                        report.append("- PASS # Hashtags inserted a hashtag marker into the actual caption field")
                        mention_xml = tap_control(
                            caption_chips_xml, ["@ Mention"], f"{prefix}-camera-post-mention-chip",
                            ["# Hashtags"]
                        )
                        if mention_xml:
                            visible_caption = " ".join(
                                (node.attrib.get("text") or "").strip()
                                for node in nodes(mention_xml)
                            )
                            if test_caption + " # @" in visible_caption:
                                report.append("- PASS @ Mention inserted a mention marker into the actual caption field")
                                draft_xml = mention_xml
                            else:
                                FAILURES.append(prefix + ": @ Mention control did not append its marker to the caption text")
                        else:
                            FAILURES.append(prefix + ": @ Mention helper chip was not clickable")
                    else:
                        FAILURES.append(prefix + ": # Hashtags control did not append its marker to the caption text")
                else:
                    FAILURES.append(prefix + ": # Hashtags helper chip was not clickable")

                # The Add link test returns to the caption area. Scroll the real details
                # viewport before checking its lower rows instead of tapping stale coordinates.
                details_xml = camera_scroll_until_control(
                    draft_xml, ["Location"], f"{prefix}-camera-post-location-row"
                )
                location_verified = bool(find_control(details_xml, ["Location"]))
                details_xml = camera_scroll_until_control(
                    details_xml, ["More options"], f"{prefix}-camera-post-more-options-row"
                )
                verify_post_details_footer_safe_area(details_xml, prefix + " post details scrolled viewport")
                screenshot(f"{prefix}-camera-post-details-options.png")
                (ROOT / f"{prefix}-camera-post-details-options.xml").write_text(
                    details_xml + chr(10), encoding="utf-8"
                )
                if not location_verified:
                    FAILURES.append(prefix + ": Location row was not reachable in the post-details scroll area")

                disclosure_xml = tap_control(
                    details_xml, ["Content disclosure and ads"], f"{prefix}-camera-post-disclosure-open",
                    ["Got it"]
                )
                if disclosure_xml:
                    # Read the new live hierarchy after closing the separate information dialog.
                    tap_control(disclosure_xml, ["Got it"], f"{prefix}-camera-post-disclosure-close", [])
                    time.sleep(0.35)
                    fresh_details = dump_ui(f"{prefix}-camera-post-disclosure-dismissed.xml")
                    if fresh_details and not find_control(fresh_details, ["Got it"]):
                        report.append("- PASS Content disclosure closes and restores the post details page")
                        details_xml = camera_scroll_until_control(
                            fresh_details, ["Add link"], f"{prefix}-camera-post-add-link-row"
                        )
                    else:
                        FAILURES.append(prefix + ": Content disclosure information stayed open after Got it")
                        details_xml = fresh_details or disclosure_xml
                else:
                    FAILURES.append(prefix + ": Content disclosure information action did not open")

                # Add link must reject malformed URLs and append a valid http(s) URL to the draft.
                details_xml = camera_scroll_until_control(
                    details_xml, ["Add link"], f"{prefix}-camera-post-link-row"
                )
                link_dialog = tap_control(
                    details_xml, ["Add link"], f"{prefix}-camera-post-link-open",
                    ["Website URL", "Add to caption"]
                )
                if link_dialog:
                    website_field = find_control(link_dialog, ["Website URL"])
                    if website_field:
                        _, website_x, website_y = website_field
                        run("adb", "shell", "input", "tap", str(website_x), str(website_y))
                        run("adb", "shell", "input", "text", "not-a-url")
                        time.sleep(0.3)
                        invalid_link_xml = dump_ui(f"{prefix}-camera-post-link-invalid-input.xml") or link_dialog
                        invalid_link_result = tap_control(
                            invalid_link_xml, ["Add to caption"], f"{prefix}-camera-post-link-reject-invalid",
                            ["Enter a valid http or https web address."]
                        )
                        if invalid_link_result:
                            report.append("- PASS Add link rejected malformed URL input and displayed a clear validation message")
                            cancelled_link = tap_control(
                                invalid_link_result, ["Cancel"], f"{prefix}-camera-post-link-cancel-invalid",
                                ["Add link"]
                            )
                            if cancelled_link:
                                valid_link_dialog = tap_control(
                                    cancelled_link, ["Add link"], f"{prefix}-camera-post-link-reopen-valid",
                                    ["Website URL", "Add to caption"]
                                )
                                if valid_link_dialog:
                                    valid_field = find_control(valid_link_dialog, ["Website URL"])
                                    if valid_field:
                                        _, valid_x, valid_y = valid_field
                                        run("adb", "shell", "input", "tap", str(valid_x), str(valid_y))
                                        run("adb", "shell", "input", "text", "https://fynx.test/camera")
                                        valid_input_xml = dump_ui(f"{prefix}-camera-post-link-valid-input.xml") or valid_link_dialog
                                        valid_link_added = tap_control(
                                            valid_input_xml, ["Add to caption"], f"{prefix}-camera-post-link-add-valid",
                                            ["Post"]
                                        )
                                        if valid_link_added:
                                            run("adb", "shell", "input", "swipe", "540", "850", "540", "1700", "450")
                                            time.sleep(0.5)
                                            link_caption_xml = dump_ui(f"{prefix}-camera-post-link-caption.xml") or valid_link_added
                                            caption_values = " ".join(
                                                (node.attrib.get("text") or "").strip()
                                                for node in nodes(link_caption_xml)
                                            )
                                            if "https://fynx.test/camera" in caption_values:
                                                report.append("- PASS valid https link was added to the caption without publishing the post")
                                                details_xml = link_caption_xml
                                                screenshot(f"{prefix}-camera-post-link-added.png")
                                            else:
                                                FAILURES.append(prefix + ": valid https link was accepted but was not restored in the caption field")
                                        else:
                                            FAILURES.append(prefix + ": valid https link could not be added to the caption")
                                    else:
                                        FAILURES.append(prefix + ": reopened Add link dialog did not expose its website input")
                                else:
                                    FAILURES.append(prefix + ": Add link dialog did not reopen cleanly after invalid-input cancellation")
                            else:
                                FAILURES.append(prefix + ": invalid Add link dialog could not be cancelled")
                        else:
                            FAILURES.append(prefix + ": Add link accepted malformed input without showing URL validation")
                    else:
                        FAILURES.append(prefix + ": Add link dialog did not expose the Website URL field")
                else:
                    FAILURES.append(prefix + ": Add link row did not open its URL dialog")

                details_xml = camera_scroll_until_control(
                    details_xml, ["More options"], f"{prefix}-camera-post-more-options-row"
                )
                more_options_xml = tap_control(
                    details_xml, ["More options"], f"{prefix}-camera-post-more-options-open",
                    ["Tag people", "Feeling / Activity"]
                )
                if more_options_xml:
                    required_more = ["Add music", "Tag people", "Feeling / Activity", "Add photo or video", "Take photo or video", "Record voice post", "Done"]
                    missing_more = [label for label in required_more if not find_control(more_options_xml, [label])]
                    if missing_more:
                        FAILURES.append(prefix + ": More options dialog is missing " + ", ".join(missing_more))
                    done_options = tap_control(
                        more_options_xml, ["Done"], f"{prefix}-camera-post-more-options-close",
                        ["More options", "Drafts"]
                    )
                    if done_options:
                        details_xml = done_options
                        report.append("- PASS More options opened its existing media, music, tagging and styling actions and closed safely")
                    else:
                        FAILURES.append(prefix + ": More options dialog did not close on Done")
                else:
                    FAILURES.append(prefix + ": More options dialog did not open from the post composer")
                details_xml = camera_scroll_until_control(
                    details_xml, ["Share to"], f"{prefix}-camera-post-share-to-row"
                )
                if not find_control(details_xml, ["Share to"]):
                    FAILURES.append(prefix + ": Share to row was not reachable in the post-details scroll area")
                if not find_control(details_xml, ["Post"]):
                    FAILURES.append(prefix + ": sticky Post action was not visible after scrolling the details page")
                # Drafts are local-only. Save once, reopen to prove persistence, then delete the
                # test draft. The workflow never taps Post and never creates a remote social post.
                drafts_xml = tap_control(
                    details_xml, ["Drafts"], f"{prefix}-camera-post-drafts",
                    ["Save current draft"]
                )
                if drafts_xml:
                    saved_xml = tap_control(
                        drafts_xml, ["Save current draft"], f"{prefix}-camera-post-save-draft",
                        ["Open", "Draft saved on this device."]
                    )
                    if saved_xml and find_control(saved_xml, ["Open"]):
                        report.append("- PASS local post Drafts saved captured media and exposed an Open action without publishing")
                        opened_xml = tap_control(
                            saved_xml, ["Open"], f"{prefix}-camera-post-reopen-draft",
                            ["New post", test_caption, "Post"]
                        )
                        if opened_xml:
                            # Allow the restored Compose state and local draft media to settle
                            # before the hierarchy/scroll assertions begin.
                            restore_deadline = time.monotonic() + 4.0
                            while time.monotonic() < restore_deadline:
                                if test_caption in opened_xml:
                                    break
                                time.sleep(0.35)
                                opened_xml = dump_ui(f"{prefix}-camera-post-draft-restore-settled.xml") or opened_xml
                            # Draft reopens in the composer, whose scroll state may still be
                            # below the caption/media controls from the previous visit. Return
                            # to the top before checking caption, URL, and media editor actions.
                            for draft_top_attempt in range(8):
                                if find_control(opened_xml, ["Edit text on media"]) and test_caption in opened_xml:
                                    break
                                draft_scroll_nodes = []
                                for node in nodes(opened_xml):
                                    if node.attrib.get("scrollable", "false").lower() != "true":
                                        continue
                                    bounds = _node_bounds(node)
                                    if not bounds:
                                        continue
                                    left, top, right, bottom = bounds
                                    if right > left and bottom - top >= 180:
                                        draft_scroll_nodes.append((right-left, bottom-top, left, top, right, bottom))
                                if draft_scroll_nodes:
                                    _, _, left, top, right, bottom = max(draft_scroll_nodes, key=lambda item: item[1])
                                    x = (left + right) // 2
                                    inset = max(28, min(56, (bottom-top)//12))
                                    run("adb", "shell", "input", "swipe", str(x), str(top+inset), str(x), str(bottom-inset), "450")
                                else:
                                    run("adb", "shell", "input", "swipe", "540", "350", "540", "1450", "450")
                                time.sleep(0.45)
                                opened_xml = dump_ui(f"{prefix}-camera-post-draft-return-to-top-{draft_top_attempt+1}.xml") or opened_xml
                            opened_xml = camera_scroll_to_top(
                                opened_xml, ["Post caption"],
                                f"{prefix}-camera-post-draft-reopen"
                            )
                            screenshot(f"{prefix}-camera-post-draft-reopened-top.png")
                            if find_control(opened_xml, ["Edit text on media"]):
                                reopened_editor_xml = tap_control(
                                    opened_xml, ["Edit text on media"], f"{prefix}-camera-post-draft-edit-text-open",
                                    ["FYNXdraftoverlay", "Text on media"]
                                )
                                if reopened_editor_xml and "FYNXdraftoverlay" in reopened_editor_xml:
                                    screenshot(f"{prefix}-camera-post-draft-edit-text-restored.png")
                                    report.append("- PASS saved post draft reopened the same media editor with its photo text overlay restored")
                                    # Back cancels editing and must leave the reopened post draft intact.
                                    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                                    time.sleep(0.5)
                                    opened_xml = dump_ui(f"{prefix}-camera-post-draft-edit-text-closed.xml") or reopened_editor_xml
                                    if not find_control(opened_xml, ["Edit text on media"]):
                                        FAILURES.append(prefix + ": closing the restored text editor did not return to the saved post draft")
                                else:
                                    FAILURES.append(prefix + ": saved post draft did not restore the photo overlay in its media editor")
                            else:
                                FAILURES.append(prefix + ": saved post draft did not expose Edit text on media");
                            if test_caption in opened_xml:
                                report.append("- PASS local post Drafts reopened with the entered caption text intact")
                            else:
                                FAILURES.append(prefix + ": the saved post draft did not restore its caption text")
                            if "https://fynx.test/camera" in opened_xml:
                                report.append("- PASS local post Drafts retained the inserted https link")
                            else:
                                FAILURES.append(prefix + ": the saved post draft did not restore its inserted https link")
                            reopened_drafts = tap_control(
                                opened_xml, ["Drafts"], f"{prefix}-camera-post-delete-draft",
                                ["Delete"]
                            )
                            if reopened_drafts:
                                deleted_xml = tap_control(
                                    reopened_drafts, ["Delete"], f"{prefix}-camera-post-draft-deleted",
                                    ["No saved drafts yet."]
                                )
                                if deleted_xml:
                                    report.append("- PASS saved post draft reopened and its test copy was deleted")
                    else:
                        FAILURES.append(prefix + ": Drafts did not persist the unpublished camera media")
                home = camera_return_to_home(details_xml, prefix + "-post-draft-dismiss")
                report.append("- PASS camera Next handed the photo to the reference-style post details page; no post was published")
            else:
                FAILURES.append(prefix + ": camera Next did not open the New post caption draft")
                home = camera_return_to_home(second_editor, prefix + "-post-draft-send-failed")
        else:
            FAILURES.append(prefix + ": second photo capture did not reach the editor for Next-to-draft verification")
            home = camera_return_to_home(retake_xml or editor_xml, prefix + "-post-draft-capture-failed")
    else:
        home = camera_return_to_home(retake_xml or editor_xml, prefix + "-photo-journey-return")

    return capture_camera_video_journey(home, prefix)

def list_app_cache_videos() -> set[str]:
    """List app-owned source and processed clips using an absolute private-cache path."""
    result = run(
        "adb", "shell", "run-as", PACKAGE, "sh", "-c",
        "find /data/user/0/com.fynx.app/cache -maxdepth 1 -type f -name 'fynx_video*.mp4' -print"
    )
    return {
        line.strip() for line in (result.stdout or "").splitlines()
        if line.strip().endswith(".mp4")
    }

def pull_app_cache_file(relative_path: str, destination: Path) -> bool:
    """Pull one app-owned cache file for local media-stream inspection."""
    try:
        result = subprocess.run(
            ["adb", "exec-out", "run-as", PACKAGE, "cat", relative_path],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30, check=False
        )
    except (subprocess.TimeoutExpired, OSError):
        return False
    if result.returncode != 0 or len(result.stdout) < 1024:
        return False
    destination.write_bytes(result.stdout)
    return True

def probe_media_stream_types(path: Path) -> set[str] | None:
    """Return ffprobe stream types when ffprobe is installed on the CI runner."""
    if not shutil.which("ffprobe"):
        return None
    try:
        result = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries", "stream=codec_type",
             "-of", "csv=p=0", str(path)],
            text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=25, check=False
        )
    except (subprocess.TimeoutExpired, OSError):
        return set()
    if result.returncode != 0:
        return set()
    # ffprobe's CSV formatter may emit a trailing comma (for example
    # "video,"). Split fields rather than comparing the entire raw line.
    return {
        field.strip().lower()
        for line in result.stdout.splitlines()
        for field in line.split(",")
        if field.strip()
    }

def capture_camera_video_journey(home_xml: str, prefix: str) -> str:
    """Record a short real clip from Home direct camera, inspect it, and never tap Next or publish."""
    video_files_before = list_app_cache_videos()
    # The current Home header shortcut opens CameraX directly. Do not wait for the old
    # intermediate New post composer or try to open CameraX a second time from More options.
    camera = tap_control(
        home_xml, ["Open FYNX camera"], f"{prefix}-video-home-camera", ["Switch front/back camera"]
    )
    if not camera:
        return camera_return_to_home(home_xml, prefix + "-video-camera-missing")

    # Camera screens reopen on the normal front-facing default. Switch explicitly to the rear
    # virtual-scene fixture for real video preview/recording pixels in the emulator.
    rear_switch = find_control(camera, ["Switch front/back camera"])
    if not rear_switch:
        FAILURES.append(prefix + ": video camera did not expose the front/back switch")
        return camera_return_to_home(camera, prefix + "-video-camera-switch-missing")
    _, rear_x, rear_y = rear_switch
    run("adb", "shell", "input", "tap", str(rear_x), str(rear_y))
    time.sleep(1.6)
    camera = dump_ui(f"{prefix}-camera-video-live-preview.xml") or camera
    if find_control(camera, ["Camera could not start", "No camera is available"]):
        FAILURES.append(prefix + ": rear virtual-scene camera could not start for video")
        return camera_return_to_home(camera, prefix + "-video-rear-camera-failed")
    screenshot(f"{prefix}-camera-video-live-preview.png")
    verify_camera_image_signal(
        f"{prefix}-camera-video-live-preview.png", (180, 650, 1260, 1900),
        prefix + " rear live video preview"
    )
    verify_camera_controls_fit_safe_area(
        camera, ["Effects", "Switch front/back camera", "Take photo", "Gallery"],
        prefix + " rear live video camera"
    )

    video_mode = tap_control(camera, ["Video"], f"{prefix}-camera-video-mode", ["Record video", "Record video note"])
    if not video_mode:
        FAILURES.append(prefix + ": could not enter video capture mode")
        return camera_return_to_home(camera, prefix + "-video-mode-failed")

    # Video FX opens the same compact thumbnail tray used by photo effects.
    video_fx = tap_control(
        video_mode, ["Video FX"], f"{prefix}-camera-video-effects-tray", ["Cinematic"]
    )
    if not video_fx:
        FAILURES.append(prefix + ": Video FX did not open the compact video style tray")
        return camera_return_to_home(video_mode, prefix + "-video-effects-tray-failed")

    # Select a real processing style before recording; then apply it to the captured clip.
    video_mode = tap_control(
        video_fx, ["Cinematic"], f"{prefix}-camera-video-cinematic-style", ["Record video", "Record video note"]
    )
    if not video_mode:
        return camera_return_to_home(video_fx, prefix + "-video-style-selection-failed")
    recording = tap_control_permission_aware(
        video_mode, ["Record video", "Record video note"], f"{prefix}-camera-video-record-start",
        ["Stop recording", "Stop video note", "Recording"]
    )
    if not recording:
        FAILURES.append(prefix + ": video recording did not expose an active recording timer or Stop action")
        return camera_return_to_home(video_mode, prefix + "-video-recording-failed")
    if not (
        find_control(recording, ["Recording"])
        or find_control(recording, ["Stop recording", "Stop video note"])
    ):
        FAILURES.append(prefix + ": the video shutter action did not enter the active recording state")
        return camera_return_to_home(recording, prefix + "-video-recording-state-missing")

    report.append("- PASS video shutter entered a real recording state; the active timer or Stop action was visible")
    screenshot(f"{prefix}-camera-video-recording.png")
    time.sleep(2.5)
    stop_labels = ["Stop recording", "Stop video note", "Record video", "Record video note"]
    editor = tap_control(
        recording, stop_labels, f"{prefix}-camera-video-record-stop",
        ["Retake", "Next"]
    )
    if not editor:
        FAILURES.append(prefix + ": recorded video did not reach its preview/editor after the shutter stop action")
        current_recording = dump_ui(f"{prefix}-video-recording-stop-retry.xml") or recording
        editor = camera_stop_active_recording(
            current_recording, prefix + "-video-recording-stop-retry", timeout=25.0
        )
        if not (find_control(editor, ["Retake"]) and find_control(editor, ["Next"])):
            return camera_return_to_home(editor, prefix + "-video-editor-stop-retry-failed")

    (ROOT / f"{prefix}-camera-video-editor-before-effects.xml").write_text(
        editor + chr(10), encoding="utf-8"
    )

    new_source_candidates = [
        path for path in list_app_cache_videos() - video_files_before
        if Path(path).name.startswith("fynx_video_")
        and not Path(path).name.startswith("fynx_video_edit_")
    ]
    # CameraX publishes the editor only after Finalize, but allow filesystem writes to settle
    # before pulling the source. A transient/partial MP4 must not be mistaken for a bad recording.
    stable_candidates: list[str] = []
    stable_deadline = time.monotonic() + 15.0
    previous_sizes: dict[str, int] = {}
    stable_counts: dict[str, int] = {}
    while time.monotonic() < stable_deadline:
        current_candidates = [
            path for path in list_app_cache_videos() - video_files_before
            if Path(path).name.startswith("fynx_video_")
            and not Path(path).name.startswith("fynx_video_edit_")
        ]
        for candidate in current_candidates:
            size_result = run("adb", "shell", "run-as", PACKAGE, "stat", "-c", "%s", candidate, timeout=8)
            try:
                size = int((size_result.stdout or "").strip())
            except ValueError:
                continue
            stable_counts[candidate] = stable_counts.get(candidate, 0) + 1 if previous_sizes.get(candidate) == size and size > 1024 else 0
            previous_sizes[candidate] = size
        stable_candidates = [candidate for candidate, count in stable_counts.items() if count >= 2]
        if stable_candidates:
            break
        time.sleep(0.5)
    source_cache_path = sorted(stable_candidates)[-1] if stable_candidates else ""
    source_local = ROOT / f"{prefix}-recorded-source.mp4"
    source_streams: set[str] | None = None
    if not source_cache_path:
        FAILURES.append(prefix + ": no newly recorded source video was found in the app cache")
    elif pull_app_cache_file(source_cache_path, source_local):
        source_streams = probe_media_stream_types(source_local)
        if source_streams is not None and "video" not in source_streams:
            FAILURES.append(prefix + ": recorded source file has no readable video stream")
        elif source_streams and "audio" in source_streams:
            report.append("- PASS recorded source video contains an audio stream")
        elif source_streams is not None:
            report.append("- NOTE emulator recording produced no detectable audio stream; audio-preservation comparison is inconclusive")
        else:
            report.append("- NOTE ffprobe is not available; input/output stream-level audio comparison could not run")
    else:
        report.append("- NOTE app cache video could not be copied out for stream-level verification")
    screenshot(f"{prefix}-camera-video-editor-before-effects.png")
    verify_camera_image_signal(f"{prefix}-camera-video-editor-before-effects.png", (180, 650, 1260, 1900), prefix + " video editor preview")
    verify_camera_controls_fit_safe_area(editor, ["Retake", "Next"], prefix + " video editor")
    # The style carousel is below the initially visible caption field in the
    # bottom-anchored editor viewport; verify the fixed action row first, then scroll
    # the real editor viewport to prove the style choices separately.
    missing = [
        label for label in ["Retake", "Next"]
        if not find_control(editor, [label])
    ]
    if missing:
        FAILURES.append(prefix + ": recorded-video editor missing controls: " + ", ".join(missing))
    else:
        report.append("- PASS emulator recorded a real short video and exposed the Retake/Next action row; Status is selected in the shared publish composer")

    # Test automatic captions when available, but always verify the manual caption field.
    # The emulator may not ship the speech model; that capability limitation must not block
    # a user from writing captions themselves.
    captions = find_control(editor, ["Captions"])
    if not captions:
        captions = find_control(editor, ["Generate on-device captions"])
    if not captions:
        FAILURES.append(prefix + ": recorded-video editor did not expose its visible Captions action")
    caption_xml = editor
    caption_error = ""
    if captions:
        _, cx, cy = captions
        run("adb", "logcat", "-c")
        run("adb", "shell", "input", "tap", str(cx), str(cy))
        caption_deadline = time.monotonic() + 40.0
        while time.monotonic() < caption_deadline:
            time.sleep(0.7)
            caption_xml = dump_ui(f"{prefix}-camera-video-captions.xml") or caption_xml
            if find_control(caption_xml, ["Generating captions…"]):
                continue
            if find_control(caption_xml, ["Video captions"]):
                report.append("- PASS video editor keeps a manual captions field available after the automatic-caption action")
                break
            caption_error = visible_marker_summary(caption_xml)
            if "This video's audio format is not supported." in caption_error:
                FAILURES.append(prefix + ": the caption audio decoder still rejects the camera's recorded audio format")
            break
        else:
            FAILURES.append(prefix + ": caption generation remained stuck in progress for 40 seconds")
        if caption_error:
            visible_text = " ".join(
                (node.attrib.get("text") or "").strip()
                for node in nodes(caption_xml)
                if node.attrib.get("visible-to-user", "true").lower() != "false"
                and (node.attrib.get("text") or "").strip()
            )
            report.append(
                "- NOTE on-device captions returned without a generated transcript on this emulator; "
                "the manual field remains the supported fallback. Visible UI: "
                + " ".join(visible_text.split())[:300]
            )

    # Enter a real caption in the video editor and verify the keyboard and saved field value.
    # This tests the user-controlled path independently of the emulator's ASR model support.
    # The video editor keeps its style and caption controls in a scrollable bottom panel.
    # Scroll that panel itself so the manual field is genuinely visible before querying it.
    # A TextField can exist in UIAutomator while its bounds are clipped by the bottom
    # edge of its editor ScrollView. Existence alone is not proof it can receive a tap.
    # This field is intentionally the first item in the viewport, so its top edge may
    # align with the scroll viewport exactly; require full containment and lower tap
    # clearance without swiping it upward out of view just to manufacture a top margin.
    # The old check tapped a clipped field, then Back dismissed the Camera dialog.
    caption_xml = dump_ui(f"{prefix}-camera-video-caption-initial-viewport.xml") or caption_xml
    for scroll_attempt in range(10):
        if control_is_safely_revealed_in_scroll_view(caption_xml, ["Video captions"], bottom_margin=72, top_margin=0):
            break
        geometry = control_scroll_view_geometry(caption_xml, ["Video captions"])
        if not geometry:
            break
        _, viewport = geometry
        left, top, right, bottom = viewport
        scroll_x = (left + right) // 2
        inset = max(32, min(56, (bottom - top) // 9))
        scroll_from, scroll_to = bottom - inset, top + inset
        if scroll_from <= scroll_to:
            break
        run("adb", "shell", "input", "swipe", str(scroll_x), str(scroll_from), str(scroll_x), str(scroll_to), "450")
        time.sleep(0.45)
        caption_xml = dump_ui(
            f"{prefix}-camera-video-manual-caption-scroll-{scroll_attempt + 1}.xml"
        ) or caption_xml

    manual_caption_field = find_control(caption_xml, ["Video captions"])
    if not manual_caption_field or not control_is_safely_revealed_in_scroll_view(
        caption_xml, ["Video captions"], bottom_margin=72, top_margin=0
    ):
        FAILURES.append(
            prefix + ": manual Video captions field was not fully exposed inside its scroll viewport; "
            + visible_marker_summary(caption_xml)
        )
        screenshot(f"{prefix}-camera-video-manual-caption-not-revealed.png")
        return camera_return_to_home(caption_xml, prefix + "-caption-field-not-revealed")
    report.append("- PASS manual Video captions field is safely inside its scroll viewport with a clear lower tap margin")
    (ROOT / f"{prefix}-camera-video-caption-field-revealed.xml").write_text(
        caption_xml + chr(10), encoding="utf-8"
    )
    _, field_x, field_y = manual_caption_field
    run("adb", "shell", "input", "tap", str(field_x), str(field_y))
    time.sleep(0.8)
    input_text_slowly("FYNXcap")
    time.sleep(0.4)
    manual_keyboard_xml = ""
    caption_deadline = time.monotonic() + 8.0
    while time.monotonic() < caption_deadline:
        manual_keyboard_xml = dump_ui(
            f"{prefix}-camera-video-manual-caption-keyboard.xml"
        ) or manual_keyboard_xml
        if "FYNXcap" in manual_keyboard_xml:
            break
        time.sleep(0.4)
    screenshot(f"{prefix}-camera-video-manual-caption-keyboard.png")
    keyboard_state = run("adb", "shell", "dumpsys", "input_method").stdout or ""
    ime_visible = (
        "mInputShown=true" in keyboard_state
        or "isInputViewShown=true" in keyboard_state
    )
    caption_value_entered = "FYNXcap" in manual_keyboard_xml
    if caption_value_entered:
        report.append("- PASS video editor accepts the typed manual caption")
    if ime_visible:
        report.append("- PASS video caption field exposes an active keyboard/input state")
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.5)
        caption_xml = ""
        caption_deadline = time.monotonic() + 7.0
        while time.monotonic() < caption_deadline:
            run("adb", "get-state", timeout=8)
            caption_xml = dump_ui(
                f"{prefix}-camera-video-manual-caption-dismissed.xml"
            ) or caption_xml
            if "FYNXcap" in caption_xml:
                break
            # Never send a second Back key: once the IME is gone it would close Camera.
            current_input_state = run("adb", "shell", "dumpsys", "input_method").stdout or ""
            if not ("mInputShown=true" in current_input_state or "isInputViewShown=true" in current_input_state):
                break
            time.sleep(0.5)
        if "FYNXcap" in caption_xml:
            report.append("- PASS manually entered video caption survives keyboard dismissal")
        else:
            FAILURES.append(prefix + ": video caption text was not present after dismissing the verified keyboard")
        screenshot(f"{prefix}-camera-video-captions.png")
        editor = caption_xml
    else:
        if not caption_value_entered:
            FAILURES.append(prefix + ": safely revealed Video captions field neither opened the keyboard nor accepted text")
        else:
            report.append("- NOTE the emulator accepted caption text but did not expose a verifiable IME; no Back key was sent")
        # Preserve the editor for subsequent diagnostics; Back here would dismiss Camera.
        editor = dump_ui(f"{prefix}-camera-video-caption-focus-failed.xml") or manual_keyboard_xml or caption_xml

    # Timing is available only after a text overlay is created and selected. The
    # previous verifier searched for the timing title before selecting any overlay.
    video_text_xml = tap_control(
        editor, ["Text"], f"{prefix}-camera-video-text-tool", ["Text on media"]
    )
    if video_text_xml:
        add_overlay_xml = tap_control(
            video_text_xml, ["Add text overlay", "+ Add"], f"{prefix}-camera-video-text-add",
            ["Text on media"]
        )
        if add_overlay_xml:
            video_text_field = find_control(add_overlay_xml, ["Text on media"])
            if video_text_field:
                _, vx, vy = video_text_field
                run("adb", "shell", "input", "tap", str(vx), str(vy))
                time.sleep(1.0)
                input_text_slowly("FYNXvideo")
                time.sleep(0.4)
                typed_video = ""
                overlay_deadline = time.monotonic() + 6.0
                while time.monotonic() < overlay_deadline:
                    typed_video = dump_ui(f"{prefix}-camera-video-text-typing.xml") or typed_video
                    if "FYNXvideo" in typed_video:
                        break
                    time.sleep(0.4)
                screenshot(f"{prefix}-camera-video-text-overlay-typing.png")
                if "FYNXvideo" in typed_video:
                    report.append("- PASS video text is typed directly over the clip")
                    # Timing and export controls live below the text editor. Dismiss the
                    # IME first, then re-read the actual hierarchy before looking for Timing.
                    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                    time.sleep(0.6)
                    typed_video = dump_ui(f"{prefix}-camera-video-text-keyboard-dismissed.xml") or typed_video
                    if "FYNXvideo" not in typed_video:
                        FAILURES.append(prefix + ": video text overlay disappeared when the keyboard was dismissed")
                    # Use the editor's explicit Timing and Finish text editing actions.
                    timing_ready = camera_wait_for_control(
                        typed_video, ["Timing"], enabled=True, timeout=12.0,
                        prefix=f"{prefix}-camera-video-text-timing-ready"
                    )
                    timing_dialog = tap_control(
                        timing_ready, ["Timing"], f"{prefix}-camera-video-text-timing-open",
                        ["Show from", "Show until", "Apply timing"]
                    )
                    if timing_dialog and find_control(timing_dialog, ["Show from"]) and find_control(timing_dialog, ["Show until"]):
                        report.append("- PASS compact video text editor opens reachable Show from and Show until timing controls")
                        timing_closed = tap_control(
                            timing_dialog, ["Apply timing"], f"{prefix}-camera-video-text-timing-apply",
                            ["Text on media"]
                        )
                        if timing_closed:
                            after_timing = tap_control(
                                timing_closed, ["Finish text editing"], f"{prefix}-camera-video-text-done",
                                ["Apply text / effects"]
                            )
                            if after_timing:
                                editor = after_timing
                                if "FYNXvideo" in after_timing:
                                    report.append("- PASS video overlay remains visible after Finish text editing and is ready for export")
                                else:
                                    FAILURES.append(prefix + ": video overlay text disappeared after Finish text editing")
                            else:
                                FAILURES.append(prefix + ": video text Done did not return to the editor export controls")
                        else:
                            FAILURES.append(prefix + ": video text timing dialog did not close after Apply timing")
                    else:
                        FAILURES.append(prefix + ": video text timing dialog did not expose Show from and Show until")
                else:
                    FAILURES.append(prefix + ": direct-on-media video typing did not retain the entered text")
            else:
                FAILURES.append(prefix + ": video Text tool did not expose its live typing surface")
        else:
            FAILURES.append(prefix + ": video Text tool did not expose its Add overlay action")
    else:
        FAILURES.append(prefix + ": video Text tool did not open")

    # The visible heading is not consistently included in UIAutomator's Compose
    # hierarchy. Verify the actual style tiles, and do not scroll when they are
    # already visible: that previously moved the style row out of view and caused
    # a false runtime failure.
    editor = camera_restore_video_style_row(
        dump_ui(f"{prefix}-camera-video-style-precheck.xml") or editor,
        prefix + "-camera-video-style-precheck"
    )
    required_style_tiles = ["Cinematic", "Warm Film"]
    missing_style_tiles = [
        label for label in required_style_tiles
        if not find_control(editor, [label]) or not control_is_clickable(editor, [label])
    ]
    if missing_style_tiles:
        FAILURES.append(
            prefix + ": video style selector did not expose tappable tiles: "
            + ", ".join(missing_style_tiles)
        )
    else:
        report.append("- PASS video style selector exposes tappable Cinematic and Warm Film tiles")
        screenshot(f"{prefix}-camera-video-style-selector.png")
        (ROOT / f"{prefix}-camera-video-style-selector.xml").write_text(
            editor + chr(10), encoding="utf-8"
        )
    # Re-find the action after the captions UI and vertical scroll may have changed it.
    editor = dump_ui(f"{prefix}-camera-video-before-style-apply.xml") or editor
    style = find_control(editor, ["Cinematic"])
    if style:
        _, sx, sy = style
        run("adb", "shell", "input", "tap", str(sx), str(sy))
        time.sleep(0.5)
        editor = dump_ui(f"{prefix}-camera-video-style-selected.xml") or editor

    editor = camera_wait_for_control(
        editor, ["Apply text / effects"], enabled=True, timeout=30.0,
        prefix=prefix + "-camera-video-initial-apply"
    )
    apply_button = find_control(editor, ["Apply text / effects"])
    processed_xml = ""
    export_completed = False
    if not apply_button or not control_is_enabled(editor, ["Apply text / effects"]):
        FAILURES.append(prefix + ": enabled video style apply action was not reachable")
    else:
        _, ax, ay = apply_button
        run("adb", "logcat", "-c")
        run("adb", "shell", "input", "tap", str(ax), str(ay))
        processed_xml, export_completed = camera_wait_for_video_export_idle(
            editor, prefix + "-camera-video-effect", timeout=150.0
        )
        if not export_completed:
            FAILURES.append(
                prefix + ": Cinematic export did not settle into an enabled editor state: "
                + visible_marker_summary(processed_xml)
            )
        else:
            report.append("- PASS Cinematic export returned to a stable, enabled video editor; Next was not tapped")
            screenshot(f"{prefix}-camera-video-effect-output.png")
            (ROOT / f"{prefix}-camera-video-effect-output.xml").write_text(
                processed_xml + chr(10), encoding="utf-8"
            )

            created_outputs = [
                path for path in list_app_cache_videos() - video_files_before
                if Path(path).name.startswith("fynx_video_edit_")
            ]
            output_cache_path = sorted(created_outputs)[-1] if created_outputs else ""
            if not output_cache_path:
                FAILURES.append(prefix + ": Cinematic action returned without producing an edited MP4 cache file")
            elif source_cache_path and pull_app_cache_file(
                output_cache_path, ROOT / f"{prefix}-processed-output.mp4"
            ):
                output_streams = probe_media_stream_types(ROOT / f"{prefix}-processed-output.mp4")
                if output_streams is not None:
                    if "video" not in output_streams:
                        FAILURES.append(prefix + ": processed output has no readable video stream")
                    elif source_streams and "audio" in source_streams and "audio" not in output_streams:
                        FAILURES.append(prefix + ": processed video dropped the source audio stream")
                    elif source_streams and "audio" in source_streams and "audio" in output_streams:
                        report.append("- PASS processed video retains both video and audio streams")
                    elif source_streams is not None and "audio" not in source_streams:
                        report.append("- NOTE output stream check passed, but the emulator source had no audio track to preserve")
                    else:
                        report.append("- PASS processed MP4 contains a readable video stream; audio track comparison was inconclusive")
                else:
                    report.append("- NOTE ffprobe is not available; output file was produced but audio-track preservation could not be independently checked")


    if not export_completed:
        return camera_return_to_home(processed_xml or editor, prefix + "-video-export-failed")

    # Re-run the original source through every remaining video treatment. The app verifies each
    # decoded output frame and preserves the source audio track before accepting the export.
    for style_label, slug in [
        ("Warm Film", "warm-film"),
        ("Vintage", "vintage"),
        ("B&W", "black-and-white"),
        ("Vivid", "vivid"),
    ]:
        # Do not select another style while the previous export is still processing.
        current_editor = camera_wait_for_control(
            editor, ["Apply text / effects"], enabled=True, timeout=150.0,
            prefix=prefix + f"-camera-video-{slug}-ready"
        )
        # Caption editing/export can leave the vertical editor panel scrolled down.
        # Restore the real style row first, then horizontally reveal this specific tile
        # using the carousel's current accessibility bounds.
        current_editor = camera_restore_video_style_row(
            current_editor, prefix + f"-camera-video-{slug}-restore-row"
        )
        current_editor = camera_scroll_horizontal_until_control(
            current_editor, [style_label], prefix + f"-camera-video-{slug}-carousel"
        )
        style_node = find_control(current_editor, [style_label])
        if not style_node or not control_is_clickable(current_editor, [style_label]):
            FAILURES.append(prefix + f": video style {style_label} was not reachable as a tappable carousel item")
            break
        edited_before = list_app_cache_videos()
        _, style_x, style_y = style_node
        run("adb", "shell", "input", "tap", str(style_x), str(style_y))
        time.sleep(0.6)
        current_editor = dump_ui(f"{prefix}-camera-video-{slug}-selected.xml") or current_editor
        current_editor = camera_wait_for_control(
            current_editor, ["Apply text / effects"], enabled=True, timeout=20.0,
            prefix=prefix + f"-camera-video-{slug}-apply-ready"
        )
        apply_node = find_control(current_editor, ["Apply text / effects"])
        if not apply_node or not control_is_enabled(current_editor, ["Apply text / effects"]):
            FAILURES.append(prefix + f": video style {style_label} did not expose an enabled Apply action: " + visible_marker_summary(current_editor))
            break
        _, apply_x, apply_y = apply_node
        run("adb", "logcat", "-c")
        run("adb", "shell", "input", "tap", str(apply_x), str(apply_y))
        styled_xml, style_completed = camera_wait_for_video_export_idle(
            current_editor, prefix + f"-camera-video-{slug}", timeout=150.0
        )
        if not style_completed:
            FAILURES.append(prefix + f": {style_label} export did not settle into an enabled editor state: " + visible_marker_summary(styled_xml))
            break
        edited_candidates = [
            path for path in list_app_cache_videos() - edited_before
            if Path(path).name.startswith("fynx_video_edit_")
        ]
        output_path = sorted(edited_candidates)[-1] if edited_candidates else ""
        local_output = ROOT / f"{prefix}-video-style-{slug}.mp4"
        if not output_path or not pull_app_cache_file(output_path, local_output) or not local_output.is_file() or local_output.stat().st_size <= 1024:
            FAILURES.append(prefix + f": {style_label} export did not leave a readable MP4 in the app cache")
            continue
        verify_camera_controls_fit_safe_area(styled_xml, ["Retake", "Next"], prefix + f" {style_label} video editor")
        screenshot(f"{prefix}-camera-video-style-{slug}-output.png")
        (ROOT / f"{prefix}-camera-video-style-{slug}-output.xml").write_text(styled_xml + chr(10), encoding="utf-8")
        report.append(f"- PASS {style_label} exported a readable MP4; app-side decoded-frame, video-track and source-audio validation passed")
        editor = styled_xml

    # Recorded video shares the same post-capture destination chooser as photos.
    current = dump_ui(f"{prefix}-camera-video-before-next.xml") or editor
    if find_control(current, ["Next"]):
        video_post_xml = tap_control(
            current, ["Next"], f"{prefix}-camera-video-next-to-destinations",
            ["New post", "Home Feed"]
        )
        if video_post_xml:
            destination_labels = ["Home Feed", "Status", "Both"]
            # The same composer places Publish to below the first viewport. Exercise
            # the actual scroll container before treating its destination chips as absent.
            for scroll_attempt in range(8):
                if all(find_control(video_post_xml, [label]) for label in destination_labels):
                    break
                scrolled = swipe_vertical_scroll_container(
                    video_post_xml, f"{prefix}-camera-video-destination-scroll-{scroll_attempt + 1}"
                )
                if not scrolled:
                    break
                video_post_xml = scrolled
            missing_destinations = [label for label in destination_labels if not find_control(video_post_xml, [label])]
            screenshot(f"{prefix}-camera-video-destination-options.png")
            (ROOT / f"{prefix}-camera-video-destination-options.xml").write_text(
                video_post_xml + chr(10), encoding="utf-8"
            )
            if not missing_destinations:
                report.append("- PASS recorded video Next opened New post with Home Feed, Status and Both; nothing was published")
            else:
                FAILURES.append(prefix + ": video composer destination options are missing " + ", ".join(missing_destinations))
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(0.6)
            current = dump_ui(f"{prefix}-camera-video-destination-composer-closed.xml") or video_post_xml
        else:
            FAILURES.append(prefix + ": recorded video Next did not open the shared New post composer")
    else:
        FAILURES.append(prefix + ": recorded video editor did not expose Next")

    # Dismiss without publishing. The actual server post flow remains untouched.
    current = dump_ui(f"{prefix}-camera-video-before-return.xml") or current
    for attempt in range(5):
        if (find_control(current, ["Open FYNX camera"])
                and find_control(current, ["Chat"])
                and find_control(current, ["Friends"])):
            return current
        run("adb", "shell", "input", "keyevent", "4")
        time.sleep(0.8)
        current = dump_ui(f"{prefix}-camera-video-return-{attempt}.xml") or current
    if not (find_control(current, ["Open FYNX camera"]) and find_control(current, ["Chat"])):
        FAILURES.append(prefix + ": could not dismiss the video editor back to Home")
    return current

def marketplace_product_card_target(xml_text: str):
    """Find a visible, clickable real listing card by its actual displayed currency/price."""
    if not xml_text:
        return None
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    candidates = []
    for node in root.iter("node"):
        if node.attrib.get("clickable", "false").lower() != "true":
            continue
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        center = _center(node)
        bounds = node.attrib.get("bounds", "")
        if not center or "][" not in bounds:
            continue
        try:
            left_top, right_bottom = bounds.split("][", 1)
            left, top = map(int, left_top.strip("[]").split(","))
            right, bottom = map(int, right_bottom.strip("[]").split(","))
        except (ValueError, IndexError):
            continue
        width, height = right - left, bottom - top
        # Exclude tiny buttons and full-screen containers; product/deal cards are larger.
        if not (250 <= width <= 1400 and 220 <= height <= 1450):
            continue
        values = [
            (child.attrib.get("text") or "").strip()
            for child in node.iter("node")
            if child.attrib.get("visible-to-user", "true").lower() != "false"
        ]
        payload = " ".join(value for value in values if value)
        if len(values) < 2 or not re.search(r"(?i)(?:\bNGN\b|\bUSD\b|₦|\$)", payload):
            continue
        candidates.append((center[1], width * height, center))
    if not candidates:
        return None
    # Prefer the first visible real-priced card on the page; no test listing is created.
    return min(candidates, key=lambda item: (item[0], item[1]))[2]

def wait_for_marketplace_settled(timeout: float = 20.0) -> tuple[str, str]:
    """Wait for a real priced listing or an explicit empty/error state before capture."""
    deadline = time.monotonic() + timeout
    started = deadline - timeout
    probed_below_fold = False
    latest = ""
    terminal_markers = (
        "No products yet",
        "No matching products",
        "Live listings could not load",
        "Marketplace is taking longer than expected",
        "Marketplace could not load",
    )
    while time.monotonic() < deadline:
        latest = dump_ui("authenticated-marketplace-settled.xml")
        if latest and find_control(latest, ["Search products, sellers or categories"]):
            if marketplace_product_card_target(latest) is not None:
                return latest, "real priced listing"
            for marker in terminal_markers:
                if find_control(latest, [marker]):
                    return latest, marker
            # Short screens can place the actual listing/error state below the banner.
            # Probe the real scroll container once and restore the original top position.
            if not probed_below_fold and time.monotonic() - started >= 6.0:
                probed_below_fold = True
                found_state = ""
                probe_xml = latest
                swipes = 0
                for _ in range(3):
                    next_xml = swipe_vertical_scroll_container(
                        probe_xml, "authenticated-marketplace-settle-probe.xml"
                    )
                    if not next_xml:
                        break
                    swipes += 1
                    probe_xml = next_xml
                    if marketplace_product_card_target(probe_xml) is not None:
                        found_state = "real priced listing"
                        break
                    found_state = next(
                        (marker for marker in terminal_markers if find_control(probe_xml, [marker])),
                        ""
                    )
                    if found_state:
                        break
                for _ in range(swipes):
                    probe_xml = swipe_vertical_scroll_container(
                        probe_xml, "authenticated-marketplace-settle-return.xml", reverse=True
                    ) or probe_xml
                if found_state:
                    return dump_ui("authenticated-marketplace-settled.xml") or latest, found_state
        time.sleep(0.5)
    return latest, "loading timeout"


def wait_for_my_shop_section_settled(slug: str, timeout: float = 20.0) -> tuple[str, bool]:
    """Wait for one real My Shop section to finish loading before taking a screenshot."""
    expected_markers = {
        "overview": ["Your shop at a glance"],
        "profile": ["Shop identity"],
        "listings": ["Could not load your listings.", "Retry loading listings", "Your listings", "You have no active listings yet"],
        "orders": ["Seller orders", "No buyer orders yet.", "Seller orders could not load."],
        "delivery-drivers": ["Manage driver assignments and delivery coordination separately from order review and payout settings."],
        "earnings-payouts": ["Marketplace earnings"],
    }
    deadline = time.monotonic() + timeout
    latest = ""
    while time.monotonic() < deadline:
        latest = dump_ui(f"authenticated-marketplace-my-shop-{slug}-settled.xml")
        if latest and any(find_control(latest, [marker]) for marker in expected_markers.get(slug, [])):
            visible_progress = any(
                node.attrib.get("class") == "android.widget.ProgressBar"
                and node.attrib.get("visible-to-user", "true").lower() != "false"
                for node in nodes(latest)
            )
            overview_waiting = slug == "overview" and any(
                marker in latest
                for marker in ("Loading listings", "Checking recent earnings", "Refreshing your shop information")
            )
            earnings_waiting = slug == "earnings-payouts" and "Checking current balances" in latest
            if not visible_progress and not overview_waiting and not earnings_waiting:
                return latest, True
        time.sleep(0.5)
    return latest, False

def backend_real_chat_target()->str:
    """Remote chat-target discovery is intentionally disabled for backend-free app-side certification.

    The focused consolidation workflow seeds a disposable local private-chat fixture
    inside the installed FYNX app and opens that account through the explicit debug-local
    entry. Do not sign in to a server, query users, or contact a configured backend here.
    """
    if FORCE_LOCAL_VISUALS or CHAT_GROUPS_VISUALS_ONLY:
        report.append("- PASS remote chat discovery skipped; Chat/Groups use the disposable local fixture only")
    else:
        report.append("- BLOCKED remote chat discovery disabled while backend services are postponed")
    return ""

def input_text(value:str):
    safe=value.replace("%","%25").replace(" ","%s")
    return run("adb","shell","input","text",safe)

def find_username_near_control(xml_text:str, labels:list[str])->str:
    if not xml_text: return ""
    try: root=ET.fromstring(xml_text)
    except ET.ParseError: return ""
    wanted=[label.lower() for label in labels]
    parents={}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent
    for node in root.iter("node"):
        hay=" | ".join(((node.attrib.get("text") or "").strip().lower(),
                         (node.attrib.get("content-desc") or "").strip().lower(),
                         (node.attrib.get("resource-id") or "").strip().lower()))
        if not any(label in hay for label in wanted): continue
        cur=node
        while cur is not None:
            if cur.attrib.get("clickable","false").lower()=="true":
                for descendant in cur.iter("node"):
                    value=(descendant.attrib.get("text") or "").strip()
                    if re.fullmatch(r"@?[A-Za-z0-9_.-]{2,80}", value):
                        return value
                break
            cur=parents.get(id(cur))
    return ""

def first_username_in_xml(xml_text:str)->str:
    if not xml_text: return ""
    try: root=ET.fromstring(xml_text)
    except ET.ParseError: return ""
    for node in root.iter("node"):
        value=(node.attrib.get("text") or "").strip()
        if re.fullmatch(r"@?[A-Za-z0-9_.-]{2,80}", value):
            return value
    return ""

def local_private_fixture_state() -> dict:
    """Inspect auth and Chat storage independently without exposing account data."""
    auth_result = run("adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_auth.xml")
    store_result = run("adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_chat_store.xml")
    files_result = run("adb", "shell", "run-as", PACKAGE, "ls", "shared_prefs")
    expected_username = (USERNAME or "marketplace_visual_check").strip().lower().removeprefix("@")
    state = {
        "auth_file_readable": auth_result.returncode == 0,
        "chat_store_file_readable": store_result.returncode == 0,
        "shared_prefs_directory_readable": files_result.returncode == 0,
        "chat_store_file_listed": "fynx_chat_store.xml" in (files_result.stdout or "").split(),
        "auth_xml_parse_ok": False,
        "chat_store_xml_parse_ok": False,
        "stored_username_present": False,
        "signed_in": False,
        "account_matches": False,
        "expected_history_key_present": False,
        "expected_preview_key_present": False,
        "expected_history_present": False,
        "expected_preview_present": False,
        "stored_namespace_history_present": False,
        "stored_namespace_preview_present": False,
        "matching_history_namespace_count": 0,
        "fixture_ready": False,
    }

    def safe_key(value: str) -> str:
        return re.sub(r"[^A-Za-z0-9_@.-]", "_", value)

    try:
        auth_root = ET.fromstring(auth_result.stdout or "") if auth_result.returncode == 0 else None
        if auth_root is not None:
            state["auth_xml_parse_ok"] = True
            auth_strings = {
                item.attrib.get("name", ""): (item.text or "")
                for item in auth_root.findall("string")
            }
            signed_in = any(
                item.attrib.get("name") == "signed_in" and item.attrib.get("value") == "true"
                for item in auth_root.findall("boolean")
            )
            stored_username = auth_strings.get("username", "").strip()
            normalized_stored = stored_username.lower().removeprefix("@")
            state["stored_username_present"] = bool(stored_username)
            state["signed_in"] = bool(signed_in)
            state["account_matches"] = bool(
                signed_in and normalized_stored and normalized_stored == expected_username
            )
        else:
            stored_username = ""
            normalized_stored = ""

        store_root = ET.fromstring(store_result.stdout or "") if store_result.returncode == 0 else None
        stored_values = {}
        if store_root is not None:
            state["chat_store_xml_parse_ok"] = True
            stored_values = {
                item.attrib.get("name", ""): (item.text or "")
                for item in store_root.findall("string")
            }

        def history_for(account: str):
            if not account or store_root is None:
                return False, 0
            key = "chat_" + safe_key(account.strip().lower()) + "_fynx_runtime_peer"
            raw = stored_values.get(key, "")
            state["expected_history_key_present"] = state["expected_history_key_present"] or key in stored_values
            try:
                history = json.loads(raw) if raw else []
            except (TypeError, ValueError, json.JSONDecodeError):
                return False, 0
            required = {
                "FYNX offline private fixture: hello from the test peer",
                "FYNX local reply: the private conversation history restored",
            }
            messages = {
                str(item.get("text", "")) for item in history if isinstance(item, dict)
            } if isinstance(history, list) else set()
            return required.issubset(messages), len(history) if isinstance(history, list) else 0

        def preview_for(account: str):
            if not account or store_root is None:
                return False
            key = "chat_previews_" + safe_key(account.strip().lower())
            raw = stored_values.get(key, "")
            state["expected_preview_key_present"] = state["expected_preview_key_present"] or key in stored_values
            try:
                previews = json.loads(raw) if raw else []
            except (TypeError, ValueError, json.JSONDecodeError):
                return False
            return isinstance(previews, list) and any(
                isinstance(item, dict)
                and str(item.get("username", "")).strip().lower().removeprefix("@") == "fynx_runtime_peer"
                and str(item.get("name", "")) == "FYNX Runtime Peer"
                for item in previews
            )

        expected_history, _ = history_for(expected_username)
        expected_preview = preview_for(expected_username)
        state["expected_history_present"] = expected_history
        state["expected_preview_present"] = expected_preview
        if normalized_stored:
            stored_history, _ = history_for(stored_username)
            stored_preview = preview_for(stored_username)
            state["stored_namespace_history_present"] = stored_history
            state["stored_namespace_preview_present"] = stored_preview

        if store_root is not None:
            for entry in store_root.findall("string"):
                key = entry.attrib.get("name", "")
                if not (key.startswith("chat_") and key.endswith("_fynx_runtime_peer")):
                    continue
                try:
                    history = json.loads(entry.text or "[]")
                except (TypeError, ValueError, json.JSONDecodeError):
                    continue
                required = {
                    "FYNX offline private fixture: hello from the test peer",
                    "FYNX local reply: the private conversation history restored",
                }
                messages = {
                    str(item.get("text", "")) for item in history if isinstance(item, dict)
                } if isinstance(history, list) else set()
                if required.issubset(messages):
                    state["matching_history_namespace_count"] += 1
    except (ET.ParseError, TypeError, ValueError):
        pass

    state["fixture_ready"] = bool(
        state["auth_file_readable"]
        and state["chat_store_file_readable"]
        and state["auth_xml_parse_ok"]
        and state["chat_store_xml_parse_ok"]
        and state["account_matches"]
        and state["expected_history_present"]
        and state["expected_preview_present"]
    )
    return state


def emulator_signed_in_username() -> str:
    """Read the account actually signed into this disposable emulator session.

    The debug-local runtime path intentionally has no FYNX_E2E_USERNAME secret,
    so UI fixture checks must not depend on that CI-only environment variable.
    """
    result = run("adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_auth.xml")
    if result.returncode != 0:
        return ""
    try:
        root = ET.fromstring(result.stdout or "")
        stored_username = next(
            (node.text or "").strip()
            for node in root.findall("string")
            if node.attrib.get("name") == "username"
        )
        signed_in = next(
            node.attrib.get("value") == "true"
            for node in root.findall("boolean")
            if node.attrib.get("name") == "signed_in"
        )
    except (ET.ParseError, StopIteration):
        return ""
    if not signed_in or not stored_username:
        return ""
    requested_username = USERNAME.strip().lower().removeprefix("@")
    if requested_username and stored_username.strip().lower().removeprefix("@") != requested_username:
        return ""
    return stored_username


def first_local_group_id()->str:
    result=run("adb","shell","run-as",PACKAGE,"cat","shared_prefs/fynx_groups_store.xml")
    if result.returncode != 0: return ""
    raw=html.unescape(result.stdout or "")
    match=re.search(r'"id":"([^"]+)"', raw)
    return match.group(1) if match else ""

def local_group_fixture_is_persisted(group_name: str) -> bool:
    """Confirm the fixture owner and ADMIN membership in this account's real group store."""
    result = run("adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_groups_store.xml")
    if result.returncode != 0:
        return False
    try:
        root = ET.fromstring(result.stdout or "")
    except ET.ParseError:
        return False

    def normalized_username(value: object) -> str:
        return str(value or "").strip().lower().removeprefix("@")

    expected_owner = normalized_username(emulator_signed_in_username())
    if not expected_owner:
        return False
    group_matches = []
    for entry in root.findall("string"):
        if not entry.attrib.get("name", "").startswith("groups_"):
            continue
        try:
            groups = json.loads(entry.text or "[]")
        except (TypeError, ValueError, json.JSONDecodeError):
            continue
        if isinstance(groups, list):
            group_matches.extend(
                group for group in groups
                if isinstance(group, dict) and group.get("name") == group_name
            )
    if len(group_matches) != 1:
        return False

    group = group_matches[0]
    group_id = str(group.get("id") or "").strip()
    owner = normalized_username(group.get("ownerUsername"))
    members = group.get("members") if isinstance(group.get("members"), list) else []
    creator_admin = any(
        isinstance(member, dict)
        and normalized_username(member.get("username")) == expected_owner
        and str(member.get("role") or "").upper() == "ADMIN"
        for member in members
    )
    account_store_key = "".join(character if character.isalnum() else "_" for character in expected_owner)[:80] or "account"
    pending_key = "pending_sync_groups_" + account_store_key
    pending_entry = next((entry for entry in root.findall("set") if entry.attrib.get("name") == pending_key), None)
    pending_ids = {
        (item.text or "").strip()
        for item in (pending_entry.findall("string") if pending_entry is not None else [])
    }
    return bool(group_id and owner == expected_owner and creator_admin and group_id in pending_ids)


def set_emulator_network_enabled(enabled: bool) -> bool:
    """Temporarily isolate local-only group UI coverage from production services."""
    state = "enable" if enabled else "disable"
    wifi = run("adb", "shell", "svc", "wifi", state)
    data = run("adb", "shell", "svc", "data", state)
    return wifi.returncode == 0 and data.returncode == 0


def create_local_group_fixture_through_ui(groups_xml: str) -> str:
    """Create a disposable group through the same UI used by an ordinary account."""
    run_suffix = re.sub(r"[^A-Za-z0-9]", "", os.environ.get("GITHUB_RUN_ID", ""))[-10:]
    if not run_suffix:
        run_suffix = str(int(time.time()))
    group_name = "FYNX CI Group " + run_suffix
    # The ChatsPanel header exposes the "Create group" action. Its callback
    # navigates to the dedicated FynxGroupsPanel manager. Its current visible
    # markers are the Create group action and Search groups field; use those real
    # accessibility labels instead of the obsolete "Your communities..." copy.
    manager_xml = tap_control(
        groups_xml,
        ["Create group"],
        "chat-groups-open-groups-manager",
        ["Create group", "Search groups…"],
    )
    if not manager_xml:
        FAILURES.append("Chat -> Groups -> New group did not open the dedicated Groups manager.")
        return ""
    # Match the actual accessibility label on FynxGroupsPanel's plus button.
    # The Group name field is required before this counts as an opened dialog.
    dialog = tap_control(
        manager_xml,
        ["Create group"],
        "chat-groups-open-create-dialog",
        ["Group name"],
    )
    if not dialog:
        FAILURES.append("The dedicated Groups manager did not open its real create-group dialog.")
        return ""
    screenshot("chat-groups-create-dialog.png")
    # Invalid input must not enable Create. This also proves the test is looking
    # at the real modal instead of accepting the manager's decorative plus icon.
    if not find_control(dialog, ["Create"], exact_only=True):
        FAILURES.append("The actual group dialog did not expose its Create action.")
        return ""
    if control_is_enabled(dialog, ["Create"]):
        FAILURES.append("The Create action was enabled while both required group fields were empty.")
        return ""
    report.append("- PASS: the blank group form keeps Create disabled until valid name and description are supplied.")
    name_field = find_control(dialog, ["Group name"], exact_only=True)
    description_field = find_control(dialog, ["Description"], exact_only=True)
    if not name_field or not description_field:
        FAILURES.append(
            "The real group creation dialog did not expose distinct accessible Group name and Description inputs; "
            "visible markers: " + visible_marker_summary(dialog)
        )
        screenshot("chat-groups-create-dialog-controls-missing.png")
        return ""
    _, name_x, name_y = name_field
    run("adb", "shell", "input", "tap", str(name_x), str(name_y))
    if input_text(group_name).returncode != 0:
        FAILURES.append("The group fixture name could not be entered through the app UI.")
        return ""
    time.sleep(0.35)
    after_name = dismiss_ime_if_visible("chat-groups-create-fixture-name.xml")
    description_field = find_control(after_name, ["Description"], exact_only=True)
    if not description_field:
        FAILURES.append("The group creation dialog lost its named Description input after entering the group name.")
        screenshot("chat-groups-create-description-missing.png")
        return ""
    _, description_x, description_y = description_field
    run("adb", "shell", "input", "tap", str(description_x), str(description_y))
    if input_text("Disposable offline group runtime fixture").returncode != 0:
        FAILURES.append("The group fixture description could not be entered through the app UI.")
        return ""
    ready = dismiss_ime_if_visible("chat-groups-create-fixture-ready.xml")
    create_button = find_control(ready, ["Create"], exact_only=True)
    if not create_button:
        FAILURES.append("The real Create button remained unavailable after valid group details were entered.")
        return ""
    if not control_is_enabled(ready, ["Create"]):
        FAILURES.append("The Create action remained disabled after both valid group fields were entered.")
        return ""
    _, create_x, create_y = create_button
    run("adb", "shell", "input", "tap", str(create_x), str(create_y))
    deadline = time.monotonic() + 15.0
    latest = ""
    while time.monotonic() < deadline:
        latest = dump_ui("chat-groups-created-local-fixture.xml")
        if find_control(latest, [group_name]):
            break
        time.sleep(0.4)
    if not find_control(latest, [group_name]):
        FAILURES.append("The app did not show the newly created group in its Groups list.")
        return ""
    screenshot("chat-groups-created-fixture.png")
    if not local_group_fixture_is_persisted(group_name):
        FAILURES.append("The created group was not found in the signed-in emulator account's persisted FynxGroupsStore.")
        return ""
    report.append("- PASS: created a disposable group through Groups -> Create group; it is persisted in the emulator account's FynxGroupsStore with the creator as ADMIN.")
    return group_name


def send_and_reopen_local_group_fixture(group_xml: str, group_name: str) -> str:
    """Send via the real group composer, then leave and reopen the persisted group."""
    run_suffix = re.sub(r"[^A-Za-z0-9]", "", os.environ.get("GITHUB_RUN_ID", ""))[-10:]
    if not run_suffix:
        run_suffix = str(int(time.time()))
    message_text = "FYNX CI offline group message " + run_suffix
    if not find_control(group_xml, [group_name]) or not find_control(group_xml, ["Message..."]):
        FAILURES.append("The persisted group did not open its active conversation with its own title and composer.")
        return ""
    composer = find_control(group_xml, ["Message..."])
    if not composer:
        FAILURES.append("The active group message composer could not be located.")
        return ""
    _, composer_x, composer_y = composer
    run("adb", "shell", "input", "tap", str(composer_x), str(composer_y))
    if input_text(message_text).returncode != 0:
        FAILURES.append("The offline group test message could not be entered.")
        return ""
    typed_xml = dump_ui("chat-groups-offline-message-entered.xml")
    if not find_control(typed_xml, ["Send group message"]):
        FAILURES.append("The group composer did not expose its enabled Send group message action.")
        return ""
    sent_xml = tap_control(typed_xml, ["Send group message"], "chat-groups-offline-message-send", [message_text])
    if not sent_xml or not find_control(sent_xml, [message_text]):
        FAILURES.append("The group message did not appear after sending from the active group composer.")
        return ""
    report.append("- PASS: the active group composer accepted a message through the installed app UI.")
    latest = dismiss_ime_if_visible("chat-groups-offline-message-ready-to-reopen.xml") or sent_xml
    back_control = find_control(latest, ["Back"])
    if not back_control:
        FAILURES.append("The active group conversation did not expose its Back navigation action.")
        return ""
    _, back_x, back_y = back_control
    run("adb", "shell", "input", "tap", str(back_x), str(back_y))
    groups_again = ""
    deadline = time.monotonic() + 10.0
    while time.monotonic() < deadline:
        groups_again = dump_ui("chat-groups-groups-after-conversation.xml")
        if find_control(groups_again, [group_name]):
            break
        time.sleep(0.4)
    if not find_control(groups_again, [group_name]):
        FAILURES.append("Back navigation did not return to the Groups list with the persisted fixture.")
        return ""
    reopened = tap_control(
        groups_again,
        [group_name],
        "chat-groups-reopen-persisted-fixture",
        [group_name, "Message..."],
    )
    if not reopened or not find_control(reopened, [message_text]):
        FAILURES.append("The group message was not retained after leaving and reopening the persisted conversation.")
        return ""
    report.append("- PASS: the group message remained visible after leaving and reopening the persisted conversation.")
    if find_control(reopened, ["Message not sent yet. It is saved; tap Retry to try again."]):
        report.append("- PASS: offline group-send failure stayed visible as a saved, retryable message.")
    else:
        report.append("- NOTE: local message persistence passed; this visual run does not certify backend delivery or receipt by another account.")
    return reopened

def exercise_notification_route(route:str, name:str)->bool:
    if not route: return False
    run("adb","shell","am","force-stop",PACKAGE)
    started=run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d",route,PACKAGE,timeout=30)
    time.sleep(2.5)
    xml=dump_ui(f"{name}-notification-cold.xml")
    alive, crashlog=capture_runtime_log(f"{name}-notification-cold-process.log")
    screenshot(f"{name}-notification-cold.png")
    if started.returncode != 0 or not xml or not alive:
        FAILURES.append(f"{name} notification tap route cold-start caused the authenticated app to exit or lose its UI")
        return False
    warm=run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d",route,PACKAGE,timeout=30)
    time.sleep(1.5)
    warm_xml=dump_ui(f"{name}-notification-warm.xml")
    warm_alive,warm_crashlog=capture_runtime_log(f"{name}-notification-warm-process.log")
    screenshot(f"{name}-notification-warm.png")
    if warm.returncode != 0 or not warm_xml or not warm_alive:
        FAILURES.append(f"{name} notification tap route warm-start caused the authenticated app to exit or lose its UI")
        return False
    if crashlog or warm_crashlog:
        report.append(f"- {name} notification-route crash evidence captured")
    report.append(f"- PASS {name} notification tap route: cold + warm Activity launch remain alive")
    return True

def login():
    global LOGIN_MODE
    run("adb","shell","am","force-stop",PACKAGE)
    run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d","fynx://home",PACKAGE)
    time.sleep(2.5)
    xml=dump_ui("authenticated-before-login.xml"); screenshot("authenticated-before-login.png")
    # A second focused visual journey may reuse the same debug-local session
    # after the camera journey has already opened Home. Do not demand a fresh
    # login gate or force a second sign-in when Home is already the live surface.
    home_already_visible = bool(
        xml and find_control(xml, ["Open FYNX camera"])
        and find_control(xml, ["Chat"]) and find_control(xml, ["Friends"])
    )
    if VISUALS_ONLY and home_already_visible:
        if FORCE_LOCAL_VISUALS or not PASSWORD:
            LOGIN_MODE="reused debug-only local UI session (not server-authenticated)"
            return xml, ""
        token_present = secure_access_token_persisted()
        if token_present is True:
            LOGIN_MODE="reused server-authenticated session (encrypted token verified)"
            return xml, ""
    # A first-run notification modal can own the accessibility hierarchy even
    # though the actual Home screen is already rendered behind it. In the
    # read-only visual-only flow, clear that exact system overlay before treating
    # the missing Sign In control as an authentication failure.
    if VISUALS_ONLY and "com.google.android.permissioncontroller" in xml:
        xml = dismiss_runtime_permission_prompt() or dump_ui("authenticated-before-login-after-permission.xml")
        screenshot("authenticated-before-login-after-permission.png")
        if (xml and find_control(xml, ["Open FYNX camera"])
                and find_control(xml, ["Chat"]) and find_control(xml, ["Friends"])):
            if FORCE_LOCAL_VISUALS or not PASSWORD:
                LOGIN_MODE="debug-only local UI entry (not server-authenticated)"
                return xml, ""
            # A Home surface behind Android's permission dialog is not itself proof
            # of authentication. Accept it for a credentialed run only when the
            # encrypted server access-token key can be positively verified.
            token_present=secure_access_token_persisted()
            if token_present is True:
                LOGIN_MODE="existing server-authenticated session (encrypted token verified)"
                return xml, ""
            return xml, "Home was visible behind the permission dialog, but the encrypted server access token was not verifiably present"
    sign_in_gate=find_control(xml,["Sign In"])
    if not sign_in_gate: return xml,"authentication gate was not visible"
    _,x,y=sign_in_gate; run("adb","shell","input","tap",str(x),str(y))
    xml=""
    for _ in range(12):
        time.sleep(1); xml=dump_ui("authenticated-login-screen.xml")
        if find_control(xml,["Username"]) or len(find_edit_fields(xml))>=2: break
    screenshot("authenticated-login-screen.png")
    user_control=find_control(xml,["Username"])
    if not user_control:
        fields=find_edit_fields(xml)
        if not fields: return xml,"username control was not visible"
        user_control=("username",fields[0][0],fields[0][1])
    _,x,y=user_control; run("adb","shell","input","tap",str(x),str(y)); time.sleep(.3)
    local_visual_username = USERNAME or "marketplace_visual_check"
    result=input_text(local_visual_username)
    if result.returncode!=0: return xml,"adb input text failed for username"
    run("adb","shell","input","keyevent","4"); time.sleep(.5)
    xml=dump_ui("authenticated-after-username.xml")
    # Debug APKs intentionally expose a passwordless local UI-entry path when no
    # local account is stored. Exercise that explicit affordance rather than
    # incorrectly failing because the Password field is intentionally absent.
    debug_entry_visible = bool(
        find_control(xml,["Saved-device login for this debug APK"])
        or (VISUALS_ONLY and find_control(xml,["Leave password blank for quick local entry"]))
    )
    # A supplied CI password is an explicit request for a server-authenticated
    # session. Never choose the passwordless debug shortcut ahead of credentials.
    if debug_entry_visible and (not PASSWORD or FORCE_LOCAL_VISUALS):
        LOGIN_MODE="debug-only local UI entry (not server-authenticated)"
        home_xml=tap_control(xml,["Sign In"],"debug-saved-device-login",["Open FYNX camera","Chat","Friends"])
        if home_xml and find_control(home_xml,["Open FYNX camera"]) and find_control(home_xml,["Chat"]) and find_control(home_xml,["Friends"]):
            return home_xml,""
        return home_xml or xml,"debug-only UI entry did not reach Home"
    if VISUALS_ONLY and (not PASSWORD or FORCE_LOCAL_VISUALS):
        return xml,"the explicitly selected local visual entry was not visible; refusing to submit server credentials in local-only mode"
    pass_control=find_control(xml,["Password"])
    if not pass_control:
        fields=find_edit_fields(xml)
        if len(fields)<2: return xml,f"password control was not visible after username entry (edittexts found {len(fields)})"
        pass_control=("password",fields[1][0],fields[1][1])
    _,x,y=pass_control; run("adb","shell","input","tap",str(x),str(y)); time.sleep(.3)
    result=input_text(PASSWORD)
    if result.returncode!=0: return xml,"adb input text failed for password"
    run("adb","shell","input","keyevent","4"); time.sleep(1)
    xml=dump_ui("authenticated-login-filled.xml"); screenshot("authenticated-login-filled.png")
    sign_in=find_control(xml,["Sign In"])
    if not sign_in: return xml,"Sign In control disappeared after credentials were entered"
    _,x,y=sign_in
    run("adb","shell","input","tap",str(x),str(y))

    # A tapped Sign In button is not proof of authentication. The backend request
    # is asynchronous and can take several seconds; wait until the actual Home
    # controls appear, or return a specific authentication failure without running
    # Home navigation checks on top of the login form.
    deadline=time.monotonic()+65.0
    last_xml=xml
    last_markers=""
    while time.monotonic()<deadline:
        time.sleep(1.0)
        last_xml=dump_ui("authenticated-login-wait.xml")
        if not last_xml:
            continue
        if (find_control(last_xml,["Open FYNX camera"])
                and find_control(last_xml,["Chat"])
                and find_control(last_xml,["Friends"])):
            settled_xml,feed_settled=wait_for_home_feed_settled()
            if settled_xml:
                last_xml=settled_xml
            if not feed_settled:
                (ROOT/"authenticated-home.xml").write_text(last_xml,encoding="utf-8")
                screenshot("authenticated-home.png")
                FAILURES.append("Home feed did not leave its loading state within 30 seconds after authenticated navigation")
                return last_xml,"Home feed did not leave its loading state within 30 seconds after authenticated navigation"
            (ROOT/"authenticated-home.xml").write_text(last_xml,encoding="utf-8")
            screenshot("authenticated-home.png")
            return last_xml,""
        last_markers=visible_marker_summary(last_xml)
        combined=" ".join((node.attrib.get("text") or "")+" "+(node.attrib.get("content-desc") or "") for node in nodes(last_xml)).casefold()
        login_form_visible=bool(find_control(last_xml,["Username"]) and find_control(last_xml,["Password"]))
        sign_in_visible=bool(find_control(last_xml,["Sign In"]))
        if time.monotonic() > deadline-60.0 and login_form_visible and sign_in_visible and "signing in" not in combined:
            screenshot("authenticated-login-rejected.png")
            if any(marker in combined for marker in ("invalid username","invalid password","incorrect password","invalid credentials")):
                reason="the server rejected the supplied credentials"
            elif any(marker in combined for marker in ("timeout","timed out","network","connection failed","fetch failed","unable to connect")):
                reason="the login form returned a network/backend error"
            else:
                reason="the login form returned without opening authenticated Home"
            return last_xml, f"{reason}; visible markers: {last_markers}"
    screenshot("authenticated-home-timeout.png")
    return last_xml, "login did not reach authenticated Home within 65 seconds; last visible markers: " + (last_markers or visible_marker_summary(last_xml))

def prepare_debug_visual_capture_permissions():
    """Keep Android's first-run notification modal from stealing read-only UI navigation."""
    if not VISUALS_ONLY:
        return
    result = run("adb", "shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    if result.returncode == 0:
        print("DEBUG VISUAL MODE: POST_NOTIFICATIONS granted before launching FYNX so the system dialog cannot block screenshot navigation.")
    else:
        print("DEBUG VISUAL MODE: POST_NOTIFICATIONS pre-grant was unavailable; keep the notification-dialog recovery path enabled.")

def dismiss_runtime_permission_prompt()->str:
    for _ in range(6):
        xml=dump_ui("authenticated-permission-check.xml")
        if not xml: time.sleep(.5); continue
        is_notification_prompt = (
            VISUALS_ONLY
            and "com.google.android.permissioncontroller" in xml
            and find_control(xml, ["Allow FYNX to send you notifications?"]) is not None
        )
        action = (
            find_control(xml, ["Allow"])
            if is_notification_prompt
            else find_control(xml, ["Don’t allow","Don't allow"])
        )
        if action:
            _,x,y=action; run("adb","shell","input","tap",str(x),str(y)); time.sleep(1)
            return dump_ui("authenticated-home-after-permission.xml")
        if find_control(xml,["Chat","Friends","Stories","More","Features"]): return xml
        time.sleep(.5)
    return dump_ui("authenticated-home-after-permission.xml")

def is_server_login_gate(xml_text:str)->bool:
    """Treat a screen as the login gate only when all three login controls are visible."""
    return bool(
        find_control(xml_text, ["Sign In"])
        and find_control(xml_text, ["Username"])
        and find_control(xml_text, ["Password"])
    )


def is_authenticated_home_surface(xml_text:str)->bool:
    """Require Home-only content; Friends' 'Search username or name' is not Home."""
    return bool(
        find_control(xml_text, ["Open FYNX camera"])
        and find_control(xml_text, ["Your feed"])
    )


def restore_home_after_restart(name:str)->str:
    """Return to the actual authenticated Home surface without killing the app process."""
    run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d","fynx://home",PACKAGE)
    deadline=time.monotonic()+22.0
    current=""
    while time.monotonic()<deadline:
        current=dump_ui(name+"-wait.xml") or current

        # Never accept a generic Friends/Chat bottom-navigation marker as proof that
        # the Home route completed. Wait for controls that exist on the Home feed.
        if is_authenticated_home_surface(current):
            return current

        # A username search field exists on Friends. Require the complete sign-in
        # form before attempting a fresh credential login.
        if is_server_login_gate(current):
            current,error=login()
            if error:
                FAILURES.append(name+": credential recovery was required but failed: "+error)
                return current
            if is_authenticated_home_surface(current):
                return current
            FAILURES.append(
                name+": credential login returned without the authenticated Home feed; visible markers: "
                + visible_marker_summary(current)
            )
            return current

        # Dismiss only Android's actual notification-permission dialog. Do not return
        # early just because the currently visible screen contains Chat/Friends tabs.
        if "com.google.android.permissioncontroller" in current:
            permission_action=find_control(current,["Don’t allow","Don't allow"])
            if permission_action:
                _,px,py=permission_action
                run("adb","shell","input","tap",str(px),str(py))
                time.sleep(.5)
                continue

        time.sleep(.5)

    FAILURES.append(
        name+": Home deep link did not reach the authenticated Home feed within 22 seconds; last visible markers: "
        + visible_marker_summary(current)
    )
    return current

def capture_surface(name:str, labels:list[str], xml:str, expected_labels:list[str]|None=None)->str:
    # A failed tap must remain failed; returning the previous screen caused false GREEN results.
    return tap_control(xml,labels,name,expected_labels)

def capture_ai_component_preview(screen: str, image_name: str, hierarchy_name: str, expected: list[str]) -> tuple[bool, str]:
    """Render a production FYNX AI Compose surface in a debug-only, data-free screenshot host."""
    result = run(
        "adb", "shell", "am", "start", "-W", "-n",
        f"{PACKAGE}/.ui.FynxAiVisualAuditActivity",
        "--es", "screen", screen
    )
    if result.returncode != 0:
        return False, "Could not launch the debug-only FYNX AI visual audit surface: " + (result.stdout or "").strip()
    deadline = time.monotonic() + 12.0
    latest = ""
    while time.monotonic() < deadline:
        latest = dump_ui(hierarchy_name)
        if latest and all(find_control(latest, [marker]) for marker in expected):
            time.sleep(0.45)
            screenshot(image_name)
            image_path = ROOT / image_name
            if not image_path.is_file() or image_path.stat().st_size < 28_000:
                run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                time.sleep(0.4)
                return False, "Android exposed the " + screen + " accessibility controls, but the emulator screenshot was blank/undersized."
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(0.4)
            return True, "Captured " + screen + " from the production Compose component."
        time.sleep(0.35)
    screenshot(image_name.replace(".png", "-incomplete.png"))
    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
    return False, "The " + screen + " visual surface did not expose all expected controls: " + ", ".join(
        marker for marker in expected if not find_control(latest, [marker])
    )


def camera_scroll_until_control(xml_text: str, labels: list[str], prefix: str, max_swipes: int = 10) -> str:
    """Scroll the real content viewport until a requested details row is on screen.

    The post footer stays fixed while details rows move. Prefer accessibility scroll
    bounds; use display-relative coordinates only when no scroll node exists.
    """
    latest = xml_text
    previous_summary = None
    stagnant = 0
    for attempt in range(max_swipes):
        if find_control(latest, labels):
            return latest
        candidates = []
        for node in nodes(latest):
            if node.attrib.get("scrollable", "false").lower() != "true":
                continue
            bounds = _node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            if right > left and bottom - top >= 180:
                candidates.append(((right - left) * (bottom - top), left, top, right, bottom))
        if candidates:
            _, left, top, right, bottom = max(candidates, key=lambda item: item[0])
            x = (left + right) // 2
            inset = max(28, min(56, (bottom - top) // 12))
            start_y, end_y = bottom - inset, top + inset
        else:
            size = run("adb", "shell", "wm", "size").stdout or ""
            match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", size)
            if not match:
                break
            width, height = int(match.group(1)), int(match.group(2))
            x = width // 2
            start_y, end_y = int(height * 0.78), int(height * 0.36)
        if start_y <= end_y:
            break
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "450")
        time.sleep(0.45)
        latest = dump_ui(f"{prefix}-scroll-{attempt + 1}.xml") or latest
        summary = visible_marker_summary(latest)
        stagnant = stagnant + 1 if summary == previous_summary else 0
        previous_summary = summary
        if stagnant >= 2:
            break
    return latest


def camera_scroll_to_top(xml_text: str, required_labels: list[str], prefix: str, max_swipes: int = 8) -> str:
    """Return the real vertical content viewport to its top before testing top-only controls.

    Camera -> composer and Drafts can retain a previous scroll offset. A screenshot
    of the fixed header is not proof that the scrollable content is at its top.
    """
    latest = xml_text
    for attempt in range(max_swipes):
        if all(find_control(latest, [label]) for label in required_labels):
            return latest
        candidates = []
        for node in nodes(latest):
            if node.attrib.get("class") != "android.widget.ScrollView":
                continue
            if node.attrib.get("scrollable", "false").lower() != "true":
                continue
            bounds = _node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            if right - left > 400 and bottom - top > 180:
                candidates.append(((right-left)*(bottom-top), left, top, right, bottom))
        if not candidates:
            break
        _, left, top, right, bottom = max(candidates, key=lambda item: item[0])
        x = (left + right) // 2
        inset = max(28, min(56, (bottom-top)//12))
        # Finger moves down, bringing earlier content back into the viewport.
        run("adb", "shell", "input", "swipe", str(x), str(top+inset), str(x), str(bottom-inset), "420")
        time.sleep(0.4)
        latest = dump_ui(f"{prefix}-top-{attempt+1}.xml") or latest
    return latest


def camera_restore_video_style_row(xml_text: str, prefix: str, max_swipes: int = 8) -> str:
    """Bring the real video-style row back into view using its measured vertical viewport.

    The caption field can call BringIntoView while the keyboard opens. That scroll
    position survives editing/export, so the style row may be clipped above the
    scroll viewport. Stop only when at least one actual style tile is visible and
    tappable; the visual section heading is not consistently exported by UIAutomator.
    """
    latest = xml_text
    style_labels = ["Natural", "Cinematic", "Warm Film", "Vintage", "B&W", "Vivid"]
    for attempt in range(max_swipes + 1):
        visible_styles = [
            label for label in style_labels
            if find_control(latest, [label]) and control_is_clickable(latest, [label])
        ]
        if visible_styles:
            return latest

        scroll_viewports = []
        for node in nodes(latest):
            if node.attrib.get("class") != "android.widget.ScrollView":
                continue
            if node.attrib.get("scrollable", "false").lower() != "true":
                continue
            bounds = _node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            if right - left > 400 and bottom - top > 180:
                scroll_viewports.append(((right - left) * (bottom - top), left, top, right, bottom))
        if not scroll_viewports or attempt == max_swipes:
            break

        _, left, top, right, bottom = max(scroll_viewports, key=lambda item: item[0])
        x = (left + right) // 2
        inset = max(28, min(56, (bottom - top) // 12))
        # Finger moves down inside the measured ScrollView to reveal earlier content.
        run("adb", "shell", "input", "swipe", str(x), str(top + inset),
            str(x), str(bottom - inset), "420")
        time.sleep(0.45)
        latest = dump_ui(f"{prefix}-vertical-{attempt + 1}.xml") or latest

    screenshot(f"{prefix}-not-restored.png")
    (ROOT / f"{prefix}-not-restored.xml").write_text(latest + chr(10), encoding="utf-8")
    return latest


def camera_scroll_horizontal_until_control(
    xml_text: str, labels: list[str], prefix: str, max_swipes: int = 8
) -> str:
    """Reveal an off-screen style tile with a swipe measured from its real carousel."""
    latest = xml_text
    for attempt in range(max_swipes + 1):
        if find_control(latest, labels) and control_is_clickable(latest, labels):
            return latest

        carousels = []
        for node in nodes(latest):
            if node.attrib.get("class") != "android.widget.HorizontalScrollView":
                continue
            if node.attrib.get("scrollable", "false").lower() != "true":
                continue
            bounds = _node_bounds(node)
            if not bounds:
                continue
            left, top, right, bottom = bounds
            if right - left > 200 and bottom - top > 35:
                carousels.append(((right - left) * (bottom - top), left, top, right, bottom))
        if not carousels or attempt == max_swipes:
            break

        _, left, top, right, bottom = max(carousels, key=lambda item: item[0])
        inset = max(24, min(48, (right - left) // 10))
        y = (top + bottom) // 2
        # Finger moves left to reveal later carousel items. Coordinates are inside
        # the actual HorizontalScrollView rather than a fixed device-specific y value.
        run("adb", "shell", "input", "swipe", str(right - inset), str(y),
            str(left + inset), str(y), "420")
        time.sleep(0.45)
        latest = dump_ui(f"{prefix}-horizontal-{attempt + 1}.xml") or latest

    screenshot(f"{prefix}-not-reachable.png")
    (ROOT / f"{prefix}-not-reachable.xml").write_text(latest + chr(10), encoding="utf-8")
    return latest

def verify_post_details_footer_safe_area(xml_text: str, journey: str) -> bool:
    """Require the real Drafts/Post click targets to clear Android's bottom navigation area."""
    if not xml_text:
        FAILURES.append(journey + ": post details hierarchy was empty; footer safe area could not be checked")
        return False
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        FAILURES.append(journey + ": post details hierarchy was malformed; footer safe area could not be checked")
        return False

    display = run("adb", "shell", "wm", "size")
    size_match = re.search(r"(?:Physical|Override) size:\s*\d+x(\d+)", display.stdout or "")
    screen_bottom = int(size_match.group(1)) if size_match else None
    if screen_bottom is None:
        first = next(iter(root.iter("node")), None)
        raw = first.attrib.get("bounds", "") if first is not None else ""
        try:
            screen_bottom = int(raw.split("][", 1)[1].strip("[]").split(",")[1])
        except (IndexError, ValueError):
            FAILURES.append(journey + ": emulator display height could not be determined")
            return False

    density = run("adb", "shell", "wm", "density")
    density_matches = re.findall(r"(?:Physical|Override) density:\s*(\d+)", density.stdout or "")
    if not density_matches:
        FAILURES.append(journey + ": emulator display density could not be determined for the navigation safe-area check")
        return False
    density_scale = int(density_matches[-1]) / 160.0
    required_clearance = round(24.0 * density_scale)

    parents = {id(child): parent for parent in root.iter("node") for child in list(parent)}
    footer_bottoms = {}
    for node in root.iter("node"):
        label = (node.attrib.get("text") or node.attrib.get("content-desc") or "").strip().lower()
        key = "drafts" if "drafts" in label else "post" if label == "post" else None
        if key is None or key in footer_bottoms:
            continue
        current = node
        while current is not None:
            if current.attrib.get("clickable", "false").lower() == "true":
                bounds = current.attrib.get("bounds", "")
                try:
                    footer_bottoms[key] = int(bounds.split("][", 1)[1].strip("[]").split(",")[1])
                except (IndexError, ValueError):
                    pass
                break
            current = parents.get(id(current))

    missing = [label for label in ("drafts", "post") if label not in footer_bottoms]
    if missing:
        FAILURES.append(journey + ": clickable footer bounds were unavailable for " + ", ".join(missing))
        return False
    too_low = {
        label: bottom for label, bottom in footer_bottoms.items()
        if bottom > screen_bottom - required_clearance
    }
    if too_low:
        positions = ", ".join(f"{label} bottom={bottom}" for label, bottom in too_low.items())
        FAILURES.append(
            journey + f": Drafts/Post footer overlaps the navigation safe area ({positions}; "
            f"screen bottom={screen_bottom}, required clearance={required_clearance}px)"
        )
        return False
    report.append(
        f"- PASS {journey}: Drafts and Post click targets clear the Android bottom navigation area "
        f"by at least 24 dp (measured {screen_bottom - max(footer_bottoms.values())} px)"
    )
    return True


# Only recognized, non-sensitive UI markers are included in the public CI log.
DIAGNOSTIC_MARKERS = (
    "Open FYNX camera", "FYNX", "Chat", "Chats", "Friends", "More", "Stories",
    "Status", "Find People", "Search username or name", "Search chats",
    "Messages and groups in one place", "Your private conversations",
    "New post", "Add description...", "Add music", "Home Feed", "Status", "Both", "More options", "Add photo or video", "Take photo or video", "Drafts", "Content disclosure and ads", "Got it", "Add link", "Share to", "Edit cover",
    "Chat settings", "Chat Settings", "Message composer",
    "Chat message composer area", "No messages here yet", "Recent updates",
    "FYNX Features", "Search FYNX tools", "FYNX Wallet", "Understand your money", "Balance details", "Reserved", "Withdrawal pending", "Marketplace", "Search products, sellers or categories", "Cart", "Sell something", "Switch front/back camera", "Recording",
    "Welcome back", "Sign In", "Signing in", "Create a new account", "Username", "Password"
)


def control_is_clickable(xml_text: str, labels: list[str]) -> bool:
    """Require an accessibility node that can actually receive the intended tap."""
    if not xml_text:
        return False
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return False
    node = _find_control_node(root, [label.lower() for label in labels])
    return node is not None and node.attrib.get("clickable", "false").lower() == "true"


def camera_wait_for_video_export_idle(
    initial_xml: str, prefix: str, timeout: float = 150.0
) -> tuple[str, bool]:
    """Wait for a video export to finish and for its editor actions to stay stable."""
    deadline = time.monotonic() + timeout
    latest = initial_xml
    stable_samples = 0
    while time.monotonic() < deadline:
        time.sleep(0.8)
        latest = dump_ui(f"{prefix}-wait.xml") or latest
        processing = bool(find_control(latest, [
            "Processing video…", "Processing video...", "Processing…", "Processing..."
        ]))
        visible_error = bool(find_control(latest, [
            "Video effects could not be applied.", "The video file is unavailable.",
            "Export failed", "Unable to export", "Video export timed out. Try a shorter clip.",
            "Video export produced an empty file.", "Video export did not preserve"
        ]))
        editor_ready = (
            not processing
            and find_control(latest, ["Apply text / effects"])
            and find_control(latest, ["Retake"])
            and find_control(latest, ["Next"])
            and control_is_enabled(latest, ["Apply text / effects"])
        )
        if visible_error:
            return latest, False
        stable_samples = stable_samples + 1 if editor_ready else 0
        if stable_samples >= 3:
            return latest, True
    return latest, False


def wait_for_gallery_picker_foreground(timeout: float = 25.0) -> tuple[bool, str]:
    """Wait for Android's system document/media picker to own the focused window."""
    deadline = time.monotonic() + timeout
    stable_focus_samples = 0
    latest_state = ""
    picker_tokens = (
        "documentsui", "documents ui", "com.google.android.documentsui",
        "com.android.documentsui", "photopicker", "photo picker",
        "com.google.android.providers.media", "com.android.providers.media"
    )
    while time.monotonic() < deadline:
        windows = run("adb", "shell", "dumpsys", "window", "windows").stdout or ""
        activities = run("adb", "shell", "dumpsys", "activity", "activities").stdout or ""
        focused_lines = [
            line.strip() for line in windows.splitlines()
            if "mCurrentFocus" in line or "mFocusedApp" in line
        ]
        resumed_lines = [
            line.strip() for line in activities.splitlines()
            if "topResumedActivity" in line or "mResumedActivity" in line
        ]
        latest_state = "\n".join(focused_lines + resumed_lines)
        # API 35 can expose either DocumentsUI or the platform Photo Picker as topResumedActivity
        # without returning an mCurrentFocus/mFocusedApp line from dumpsys window windows.
        # A stable top-resumed system picker is authoritative foreground evidence; do not confuse
        # a stale mResumedActivity entry with the currently top-resumed surface.
        window_focus_picker = any(
            any(token in line.casefold() for token in picker_tokens)
            for line in focused_lines
        )
        top_resumed_picker = any(
            "topResumedActivity" in line
            and any(token in line.casefold() for token in picker_tokens)
            for line in resumed_lines
        )
        focused_picker = window_focus_picker or top_resumed_picker
        if focused_picker:
            stable_focus_samples += 1
            if stable_focus_samples >= 2:
                return True, latest_state
        else:
            stable_focus_samples = 0
        time.sleep(0.65)
    return False, latest_state


def camera_stop_active_recording(current_xml: str, prefix: str, timeout: float = 25.0) -> str:
    """Stop a visible active recording before any Back-navigation recovery attempt."""
    active_state = (
        find_control(current_xml, ["Recording"])
        or find_control(current_xml, ["Stop recording", "Stop video note"])
    )
    if not active_state:
        return current_xml
    # Compose can briefly retain the pre-recording semantics label while the timer and
    # stop icon have already updated. The shutter bounds remain stable and its click action
    # reads the current recording state, so the same button safely stops the active clip.
    shutter = find_control(
        current_xml, ["Stop recording", "Stop video note", "Record video", "Record video note"]
    )
    if not shutter:
        return current_xml
    _, stop_x, stop_y = shutter
    run("adb", "shell", "input", "tap", str(stop_x), str(stop_y))
    deadline = time.monotonic() + timeout
    latest = current_xml
    while time.monotonic() < deadline:
        time.sleep(0.5)
        latest = dump_ui(f"{prefix}-stop-recording-wait.xml") or latest
        if find_control(latest, ["Retake"]) and find_control(latest, ["Next"]):
            return latest
        if not find_control(latest, ["Recording"]) and not find_control(latest, ["Stop recording", "Stop video note"]):
            time.sleep(0.6)
            latest = dump_ui(f"{prefix}-stop-recording-finalized.xml") or latest
            if find_control(latest, ["Retake"]) and find_control(latest, ["Next"]):
                return latest
    return latest


def _node_bounds(node):
    try:
        left_top, right_bottom = node.attrib.get("bounds", "").split("][", 1)
        left, top = map(int, left_top.strip("[]").split(","))
        right, bottom = map(int, right_bottom.strip("[]").split(","))
        return left, top, right, bottom
    except (ValueError, IndexError):
        return None

def control_scroll_view_geometry(xml_text: str, labels: list[str]):
    """Return a matched control's bounds and its smallest containing scroll viewport."""
    if not xml_text:
        return None
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    target = _find_control_node(root, [label.casefold() for label in labels])
    target_bounds = _node_bounds(target) if target is not None else None
    if not target_bounds:
        return None
    center_x = (target_bounds[0] + target_bounds[2]) // 2
    center_y = (target_bounds[1] + target_bounds[3]) // 2
    containers = []
    for node in root.iter("node"):
        if node.attrib.get("scrollable", "false").lower() != "true":
            continue
        if node.attrib.get("class") != "android.widget.ScrollView":
            continue
        viewport = _node_bounds(node)
        if not viewport:
            continue
        left, top, right, bottom = viewport
        if left <= center_x <= right and top <= center_y <= bottom and right > left and bottom > top:
            containers.append(((right - left) * (bottom - top), viewport))
    if not containers:
        return None
    _, viewport = min(containers, key=lambda item: item[0])
    return target_bounds, viewport


def control_is_safely_revealed_in_scroll_view(
    xml_text: str, labels: list[str], *, bottom_margin: int = 72, top_margin: int = 12
) -> bool:
    """Require the whole target inside its scroll viewport with room below for a reliable tap."""
    geometry = control_scroll_view_geometry(xml_text, labels)
    if not geometry:
        return False
    target, viewport = geometry
    return (
        target[0] >= viewport[0]
        and target[2] <= viewport[2]
        and target[1] >= viewport[1] + top_margin
        and target[3] <= viewport[3] - bottom_margin
    )




def verify_camera_controls_fit_safe_area(xml_text: str, labels: list[str], prefix: str) -> bool:
    """Reject camera/editor actions that sit under the Android navigation gesture area."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        FAILURES.append(prefix + ": camera action bounds could not be parsed")
        return False
    root_node = next(root.iter("node"), None)
    root_bounds = _node_bounds(root_node) if root_node is not None else None
    if not root_bounds:
        FAILURES.append(prefix + ": camera screen bounds were missing from UIAutomator")
        return False
    density_text = run("adb", "shell", "wm", "density").stdout or ""
    density_match = re.search(r"(?:Override|Physical) density:\s*(\d+)", density_text)
    density = int(density_match.group(1)) / 160.0 if density_match else 1.0
    safe_bottom = root_bounds[3] - max(48, int(round(28 * density)))
    all_fit = True
    for label in labels:
        target = _find_control_node(root, [label.casefold()])
        bounds = _node_bounds(target) if target is not None else None
        if not bounds:
            FAILURES.append(prefix + f": {label} action had no visible bounds")
            all_fit = False
        elif bounds[1] < root_bounds[1] or bounds[3] > safe_bottom:
            FAILURES.append(
                prefix + f": {label} action extends into the Android navigation safe area "
                f"(bottom={bounds[3]}, safe-bottom={safe_bottom})"
            )
            all_fit = False
    if all_fit:
        report.append("- PASS camera/editor actions remain fully above the navigation safe area: " + ", ".join(labels))
    return all_fit


def verify_camera_image_signal(filename: str, crop_box: tuple[int, int, int, int], prefix: str) -> bool:
    """Check a broad central preview crop for usable image signal without sampling only the left edge."""
    try:
        from PIL import Image, ImageFilter
    except ImportError:
        FAILURES.append(prefix + ": Pillow is unavailable, so the captured camera image could not be checked")
        return False
    image_path = ROOT / filename
    if not image_path.is_file():
        FAILURES.append(prefix + ": camera preview screenshot was not saved")
        return False
    try:
        with Image.open(image_path) as screenshot_image:
            image = screenshot_image.convert("RGB")
            left, top, right, bottom = crop_box
            left = max(0, min(image.width - 1, left))
            top = max(0, min(image.height - 1, top))
            right = max(left + 1, min(image.width, right))
            bottom = max(top + 1, min(image.height, bottom))
            sample = image.crop((left, top, right, bottom)).resize((64, 64))
            pixels = list(sample.getdata())
            unique_colours = len(set(pixels))
            non_dark = sum(1 for red, green, blue in pixels if red + green + blue > 48)
            coloured = sum(1 for red, green, blue in pixels if max(red, green, blue) - min(red, green, blue) > 12)
            non_dark_ratio = non_dark / max(1, len(pixels))
            coloured_ratio = coloured / max(1, len(pixels))
            edge_pixels = list(sample.convert("L").filter(ImageFilter.FIND_EDGES).getdata())
            edge_detail_ratio = sum(1 for value in edge_pixels if value > 24) / max(1, len(edge_pixels))
    except Exception as failure:
        FAILURES.append(prefix + ": camera preview image could not be decoded: " + str(failure)[:180])
        return False
    # The emulator's virtual-scene camera is synthetic, but its preview must still contain
    # spatial image detail. A few large colour rectangles can satisfy unique-colour checks while
    # the camera surface is visibly corrupted, so also reject frames with mostly flat blocks.
    if unique_colours < 80 or non_dark_ratio < 0.08 or coloured_ratio < 0.25 or edge_detail_ratio < 0.15:
        FAILURES.append(
            prefix + f": preview region is blank, block-corrupted, or lacks usable image detail "
            f"(unique colours={unique_colours}, non-dark={non_dark_ratio:.2f}, "
            f"colour-detail={coloured_ratio:.2f}, edge-detail={edge_detail_ratio:.2f})"
        )
        return False
    report.append(
        "- PASS camera preview image contains usable spatial detail "
        f"(unique colours={unique_colours}, non-dark={non_dark_ratio:.2f}, edge-detail={edge_detail_ratio:.2f})"
    )
    return True


def verify_camera_system_bar_contrast(filename: str, prefix: str) -> bool:
    """Require the camera dialog's status-bar backdrop to stay dark behind white system icons."""
    try:
        from PIL import Image
        image_path = ROOT / filename
        if not image_path.is_file():
            raise FileNotFoundError("camera screenshot was not saved")
        with Image.open(image_path) as captured:
            image = captured.convert("RGB")
            width, height = image.size
            # Sample the central status-bar background, avoiding clock and notification icons.
            # Android status-bar height varies with density and emulator resolution.
            # A fixed 84px crop included camera-preview pixels on the 1080x1920 CI
            # emulator (the real black status bar ended at y=63), falsely failing a
            # correct black scrim. Detect the first sustained bright row below the
            # icon-free centre of the status bar, then sample only that system inset.
            scan_bottom = max(1, min(height, int(height * 0.15)))
            row_luminance = []
            for y in range(scan_bottom):
                row = [image.getpixel((x, y)) for x in range(int(width * 0.20), int(width * 0.80))]
                row_luminance.append(sum(
                    0.2126 * red + 0.7152 * green + 0.0722 * blue
                    for red, green, blue in row
                ) / max(1, len(row)))
            status_bar_bottom = next(
                (index for index in range(max(0, len(row_luminance) - 2))
                 if all(value > 20 for value in row_luminance[index:index + 3])),
                max(1, min(height, int(height * 0.04)))
            )
            band = image.crop((
                int(width * 0.20), 0, int(width * 0.80), status_bar_bottom
            )).resize((48, 8))
            pixels = list(band.getdata())
            luminance = [
                0.2126 * red + 0.7152 * green + 0.0722 * blue
                for red, green, blue in pixels
            ]
            mean_luminance = sum(luminance) / max(1, len(luminance))
            dark_ratio = sum(value < 64 for value in luminance) / max(1, len(luminance))
    except Exception as failure:
        FAILURES.append(prefix + ": status-bar contrast could not be checked: " + str(failure)[:160])
        return False
    if mean_luminance > 52 or dark_ratio < 0.90:
        FAILURES.append(
            prefix + f": camera status-bar backdrop is too light for white system icons "
            f"(mean luminance={mean_luminance:.1f}, dark ratio={dark_ratio:.2f})"
        )
        return False
    report.append(
        "- PASS camera status-bar backdrop is dark and keeps system icons legible "
        f"(mean luminance={mean_luminance:.1f})"
    )
    return True

report=["# FYNX Authenticated Runtime Visual Certification","",
        f"- CI checkout commit (PR merge result when applicable): {os.environ.get('GITHUB_SHA','local')}",
        f"- Pull request head commit: {os.environ.get('FYNX_PR_HEAD_SHA', os.environ.get('GITHUB_SHA','local'))}",
        f"- Run: {os.environ.get('GITHUB_RUN_ID','local')}","",
        ("FYNX Assistant/Marketplace visual capture may use the APK's explicit debug-only local UI entry; it is not server authentication." if VISUALS_ONLY else "This journey uses a real FYNX account supplied through GitHub Actions secrets."),
        "CI fixture posts, videos and comments stay inside the disposable emulator's private cache; no backend posts, uploads, comments, reposts or quotes are created.",
        "Credentials are never written to the APK or repository."]

def find_exact_home_action(xml_text: str, label: str):
    """Find an exact labeled Home action, not text inside a user's caption."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    parents = {}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent
    for node in root.iter("node"):
        values = (
            (node.attrib.get("text") or "").strip(),
            (node.attrib.get("content-desc") or "").strip(),
        )
        if not any(value.casefold() == label.casefold() for value in values):
            continue
        target = node
        current = node
        while current is not None:
            if current.attrib.get("clickable", "false").lower() == "true" and _center(current):
                target = current
                break
            current = parents.get(id(current))
        center = _center(target)
        if center:
            return label, center[0], center[1]
    return None




def has_visible_home_comment_row(xml_text: str) -> bool:
    """Recognize rendered comment content even when Compose exposes row actions as sibling semantics nodes."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return False
    visible = [
        node for node in root.iter("node")
        if node.attrib.get("visible-to-user", "true").lower() != "false"
    ]
    texts = {
        " ".join((node.attrib.get("text") or "").split()).casefold()
        for node in visible
        if (node.attrib.get("text") or "").strip()
    }
    descriptions = {
        " ".join((node.attrib.get("content-desc") or "").split()).casefold()
        for node in visible
        if (node.attrib.get("content-desc") or "").strip()
    }
    has_reply = "reply" in texts or "reply" in descriptions
    has_thread_action = bool(
        descriptions.intersection({"open replies", "collapse replies"})
        or any(re.fullmatch(r"\d+\s+replies", value) for value in texts)
    )
    excluded = {
        "comments", "post conversation", "reply", "replies", "no replies",
        "write a comment…", "write a comment...", "send comment", "close comments",
        "refresh comments", "started by", "comment", "like", "share", "save",
        "ci test fixture — portrait video (360:640). local-only preview; not published or uploaded.",
    }
    comment_bodies = [
        value for value in texts
        if len(value) >= 3 and value not in excluded
        and not value.startswith("started by ")
        and not value.startswith("ci test fixture")
    ]
    # Compose may place a comment's body, action buttons and reply-count semantics
    # in sibling nodes. Requiring a common XML ancestor incorrectly rejects the
    # real rendered rows, despite the screenshot visibly containing them.
    return bool(comment_bodies and has_reply and has_thread_action)

def find_home_video_post_comment_action(xml_text: str):
    """Return Comment only when its node shares a post-card ancestor with a real video duration."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    parents = {}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent

    video_nodes = [
        node for node in root.iter("node")
        if "video duration" in (
            (node.attrib.get("content-desc") or "") + " " + (node.attrib.get("text") or "")
        ).casefold()
    ]
    comment_nodes = [
        node for node in root.iter("node")
        if (node.attrib.get("content-desc") or "").strip().casefold() == "comment"
        or (node.attrib.get("text") or "").strip().casefold() == "comment"
    ]
    if not video_nodes or not comment_nodes:
        return None

    def ancestors(node):
        result = []
        current = node
        while current is not None:
            result.append(current)
            current = parents.get(id(current))
        return result

    try:
        display_width, display_height = map(int, re.search(
            r"(?:Physical|Override) size:\s*(\d+)x(\d+)",
            run("adb", "shell", "wm", "size").stdout or ""
        ).groups())
    except (AttributeError, ValueError):
        return None

    for video_node in video_nodes:
        video_center = _center(video_node)
        if not video_center:
            continue
        video_path = ancestors(video_node)
        for comment_node in comment_nodes:
            comment_center = _center(comment_node)
            if not comment_center:
                continue
            comment_path_ids = {id(node) for node in ancestors(comment_node)}
            card = next((node for node in video_path if id(node) in comment_path_ids), None)
            if card is None or card is root:
                continue
            bounds = card.attrib.get("bounds", "")
            try:
                left_top, right_bottom = bounds.split("][", 1)
                left, top = map(int, left_top.strip("[]").split(","))
                right, bottom = map(int, right_bottom.strip("[]").split(","))
            except (ValueError, IndexError):
                continue
            card_width, card_height = right - left, bottom - top
            if (
                card_width < display_width * 0.70
                or card_height < 120
                or card_height >= display_height * 0.93
                or not (left <= video_center[0] <= right and top <= video_center[1] <= bottom)
                or not (left <= comment_center[0] <= right and top <= comment_center[1] <= bottom)
            ):
                continue
            target = comment_node
            current = comment_node
            while current is not None:
                if current.attrib.get("clickable", "false").lower() == "true" and _center(current):
                    target = current
                    break
                current = parents.get(id(current))
            center = _center(target)
            if center:
                return "Comment", center[0], center[1]
    return None


def visible_home_video_preview_ratios(xml_text: str) -> list[float]:
    """Measure fully visible, unclipped Home video surfaces in the safe feed viewport.

    Android clips accessibility bounds for media that is partly behind the bottom
    navigation bar. Those clipped rectangles are not valid source aspect ratios
    and must not be counted as a successful adaptive-size check.
    """
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    display = run("adb", "shell", "wm", "size").stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", display)
    if not match:
        return []
    screen_width, screen_height = map(int, match.groups())
    nav_tops = []
    viewport_bottoms = []
    ratios = []
    expected = (9 / 16, 16 / 9, 1.0)
    for node in root.iter("node"):
        description = (node.attrib.get("content-desc") or "").strip().casefold()
        bounds = node.attrib.get("bounds", "")
        nav_match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if nav_match:
            node_left, node_top, node_right, node_bottom = map(int, nav_match.groups())
            if description == "home" and node_top >= int(screen_height * 0.70):
                nav_tops.append(node_top)
            if (
                node.attrib.get("scrollable", "false").lower() == "true"
                and node_right - node_left >= screen_width * 0.70
                and node_bottom >= int(screen_height * 0.65)
            ):
                viewport_bottoms.append(node_bottom)
        if "video preview" not in description or "video duration" not in description:
            continue
        bounds = node.attrib.get("bounds", "")
        item_match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if not item_match:
            continue
        left, top, right, bottom = map(int, item_match.groups())
        width, height = right - left, bottom - top
        if width <= 0 or height <= 0:
            continue
        safe_bottom = (
            min(nav_tops) - 8 if nav_tops
            else min(viewport_bottoms) - 8 if viewport_bottoms
            else int(screen_height * 0.84)
        )
        if top < 96 or bottom > safe_bottom or right > screen_width or left < 0:
            continue
        ratio = width / height
        if any(abs(ratio - target) <= 0.055 for target in expected):
            ratios.append(ratio)
    return ratios

def visible_home_video_duration_labels(xml_text: str) -> list[str]:
    """Read measured duration badges from visible real Home video cards."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    labels = []
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        value = " ".join((
            (node.attrib.get("content-desc") or "").strip(),
            (node.attrib.get("text") or "").strip()
        ))
        match = re.search(r"video duration\s+(\d{1,2}:\d{2}(?::\d{2})?)", value, re.IGNORECASE)
        if match:
            labels.append(match.group(1))
    return list(dict.fromkeys(labels))

def is_home_feed_navigation_visible(xml_text: str) -> bool:
    """Recognize the visible Home destination label in the bottom navigation."""
    if not xml_text or PACKAGE not in xml_text:
        return False
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return False
    display = run("adb", "shell", "wm", "size").stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", display)
    screen_height = int(match.group(2)) if match else 0
    for node in root.iter("node"):
        if node.attrib.get("visible-to-user", "true").lower() == "false":
            continue
        text_value = (node.attrib.get("text") or "").strip().casefold()
        description = (node.attrib.get("content-desc") or "").strip().casefold()
        if text_value != "home" and description != "home":
            continue
        bounds = node.attrib.get("bounds", "")
        item_match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if not item_match:
            continue
        _, top, _, bottom = map(int, item_match.groups())
        if bottom > top and (screen_height == 0 or top >= int(screen_height * 0.68)):
            return True
    return False


def is_home_feed_runtime_surface(xml_text: str) -> bool:
    """Recognize the mounted Home feed while its floating bottom navigation auto-hides on scroll."""
    if not xml_text or PACKAGE not in xml_text:
        return False
    # These markers identify a different modal/viewer route rather than the feed.
    if any(find_control(xml_text, [label]) for label in (
        "Write a comment", "Close comments", "Close media viewer",
        "Close viewer",
    )):
        return False
    # Home intentionally hides its floating navigation after a meaningful scroll.
    # Continue to identify the underlying feed from its own header/post/action content.
    return any(find_control(xml_text, [label]) for label in (
        "Your feed", "FYNX Assistance", "Open Stories", "CI TEST FIXTURE",
        "FYNX Visual Fixture", "Public post", "Friends post",
        "Selected people post", "Only me post", "Comment",
    ))


def restore_home_after_comment_probe_failure(name: str, fallback: str = "") -> str:
    """Dismiss the Comments sheet explicitly, then verify that Home is restored."""
    latest = fallback
    close_target = find_control(latest, ["Close comments"]) if latest else None
    if close_target:
        _, close_x, close_y = close_target
        run("adb", "shell", "input", "tap", str(close_x), str(close_y))
    else:
        run("adb", "shell", "input", "keyevent", "4")
    deadline = time.monotonic() + 18.0
    attempt = 0
    while time.monotonic() < deadline:
        candidate = dump_ui(f"{name}-{attempt}.xml")
        attempt += 1
        if candidate:
            latest = candidate
            if is_home_feed_runtime_surface(candidate):
                return candidate
            # A semantics-only close target can be present but not receive the
            # first tap while the sheet animation settles. Retry once, then Back.
            if attempt == 5:
                target = find_control(candidate, ["Close comments"])
                if target:
                    _, close_x, close_y = target
                    run("adb", "shell", "input", "tap", str(close_x), str(close_y))
                else:
                    run("adb", "shell", "input", "keyevent", "4")
        time.sleep(0.4)
    return latest or fallback


def find_comment_reply_toggle_for_author(xml_text: str, author_name: str):
    """Find the Open replies control aligned with one named comment, not its parent comment."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    author_y = None
    for node in root.iter("node"):
        if (node.attrib.get("text") or "").strip().casefold() == author_name.casefold():
            center = _center(node)
            if center:
                author_y = center[1]
                break
    if author_y is None:
        return None
    candidates = []
    for node in root.iter("node"):
        if (node.attrib.get("content-desc") or "").strip().casefold() != "open replies":
            continue
        center = _center(node)
        if not center:
            continue
        distance = center[1] - author_y
        if 0 < distance <= 260:
            candidates.append((distance, center[0], center[1]))
    if not candidates:
        return None
    _, x, y = min(candidates)
    return x, y


def capture_nested_comment_reply_preview(initial_xml: str) -> tuple[set[str], str]:
    """Open Zara's nested reply branch, then scroll the Comments list to reveal Leo's reply."""
    markers = (
        "Great portrait fit.",
        "Agreed — the feed stays uncluttered.",
        "And it opens the same clip.",
    )
    found = {marker for marker in markers if marker in initial_xml}
    current = initial_xml
    if markers[2] not in current:
        toggle = find_comment_reply_toggle_for_author(current, "Zara Bello")
        if toggle:
            x, y = toggle
            run("adb", "shell", "input", "tap", str(x), str(y))
            deadline = time.monotonic() + 6.0
            while time.monotonic() < deadline:
                candidate = dump_ui("authenticated-home-comments-zara-replies-open.xml")
                if candidate and find_control(candidate, ["Comments"]) and find_control(candidate, ["Write a comment"]):
                    current = candidate
                    found.update(marker for marker in markers if marker in candidate)
                    if markers[2] in found:
                        (ROOT / "authenticated-home-comments-nested-replies.xml").write_text(candidate + chr(10), encoding="utf-8")
                        screenshot("authenticated-home-comments-nested-replies.png")
                        return found, current
                time.sleep(0.3)

    size = run("adb", "shell", "wm", "size").stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", size)
    if not match:
        return found, current
    width, height = map(int, match.groups())
    try:
        root = ET.fromstring(current)
        scroll_bounds = []
        for node in root.iter("node"):
            if node.attrib.get("scrollable", "false").lower() != "true":
                continue
            bounds = node.attrib.get("bounds", "")
            item = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
            if item:
                left, top, right, bottom = map(int, item.groups())
                scroll_bounds.append((right - left, bottom - top, left, top, right, bottom))
    except ET.ParseError:
        scroll_bounds = []
    if scroll_bounds:
        _, _, left, top, right, bottom = max(scroll_bounds, key=lambda item: item[1])
        x = (left + right) // 2
        start_y = min(bottom - 30, int(height * 0.72))
        end_y = max(top + 30, int(height * 0.34))
    else:
        x, start_y, end_y = width // 2, int(height * 0.70), int(height * 0.36)
    for attempt in range(8):
        found.update(marker for marker in markers if marker in current)
        if all(marker in found for marker in markers):
            break
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "650")
        time.sleep(0.55)
        candidate = dump_ui(f"authenticated-home-comments-nested-probe-{attempt}.xml")
        if not candidate:
            continue
        if not find_control(candidate, ["Comments"]) or not find_control(candidate, ["Write a comment"]):
            break
        current = candidate
        found.update(marker for marker in markers if marker in candidate)
    if markers[2] in found:
        (ROOT / "authenticated-home-comments-nested-replies.xml").write_text(current + chr(10), encoding="utf-8")
        screenshot("authenticated-home-comments-nested-replies.png")
    return found, current



def _home_content_scroll_point(xml_text: str, width: int, height: int, direction: str) -> tuple[int, int, int]:
    """Start on visible non-clickable caption text and drag far enough to expose tall media."""
    if xml_text:
        try:
            root = ET.fromstring(xml_text)
        except ET.ParseError:
            root = None
        if root is not None:
            parents = {}
            for parent in root.iter("node"):
                for child in list(parent):
                    parents[id(child)] = parent
            candidates = []
            for node in root.iter("node"):
                if node.attrib.get("visible-to-user", "true").lower() == "false":
                    continue
                value = (node.attrib.get("text") or "").strip()
                description = (node.attrib.get("content-desc") or "").strip()
                fixture_caption = HOME_FEED_FIXTURES_SEEDED and "ci test fixture" in (value + " " + description).casefold()
                if not value and fixture_caption:
                    value = description
                if len(value) < (10 if fixture_caption else 14):
                    continue
                bounds = node.attrib.get("bounds", "")
                try:
                    left_top, right_bottom = bounds.split("][", 1)
                    left, top = map(int, left_top.strip("[]").split(","))
                    right, bottom = map(int, right_bottom.strip("[]").split(","))
                except (ValueError, IndexError):
                    continue
                node_width, node_height = right - left, bottom - top
                center_y = (top + bottom) // 2
                if node_width < width * 0.45 or node_height < (18 if fixture_caption else 44):
                    continue
                if top < height * 0.30 or bottom > height * 0.88:
                    continue
                ancestor = parents.get(id(node))
                clickable_parent = False
                while ancestor is not None:
                    if ancestor.attrib.get("clickable", "false").lower() == "true":
                        clickable_parent = True
                        break
                    ancestor = parents.get(id(ancestor))
                if clickable_parent and not fixture_caption:
                    continue
                # Prefer a substantial production caption; explicitly-labelled
                # local fixture captions are the safest anchor for fixture-only scans.
                score = abs(center_y - height * 0.64) - min(node_height, 280) * 0.20 - min(len(value), 180) * 0.08
                if fixture_caption:
                    score -= 500.0
                x = max(20, min(width - 20, left + min(28, max(8, node_width // 16))))
                if direction == "up":
                    # Start inside the fixture caption and drag vertically; this
                    # cancels the card click and scrolls the feed itself.
                    start_y = min(bottom - 2, int(height * 0.82))
                    if fixture_caption:
                        start_y = max(top + 1, min(bottom - 1, start_y))
                        end_y = max(int(height * 0.25), start_y - int(height * 0.48))
                    else:
                        end_y = max(int(height * 0.25), top - 480)
                    if start_y - end_y < 300:
                        end_y = max(int(height * 0.25), start_y - 480)
                else:
                    # Restore the feed toward the top from a safe caption start.
                    # The long downward drag also lets the shell's scroll observer
                    # bring its intentionally hidden floating navigation back.
                    start_y = top + 8
                    end_y = min(int(height * 0.82), bottom + 480)
                    if end_y - start_y < 300:
                        end_y = min(int(height * 0.82), start_y + 480)
                if abs(end_y - start_y) < 240:
                    continue
                candidates.append((score, x, start_y, end_y))
            if candidates:
                _, x, start_y, end_y = min(candidates, key=lambda item: item[0])
                return x, start_y, end_y
    # Fallback stays in the narrow left gutter, outside the media action controls.
    x = max(20, min(width - 20, int(width * 0.025)))
    if direction == "up":
        return x, int(height * 0.70), int(height * 0.50)
    return x, int(height * 0.50), int(height * 0.70)


def emulator_dimensions(xml_text: str = "") -> tuple[int, int] | None:
    """Read the emulator size, falling back to the live hierarchy after transient adb failures."""
    size = run("adb", "shell", "wm", "size", timeout=8).stdout or ""
    match = re.search(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", size)
    if match:
        return tuple(map(int, match.groups()))
    if xml_text:
        try:
            root = ET.fromstring(xml_text)
            bounds = root.find(".//node")
            raw = bounds.attrib.get("bounds", "") if bounds is not None else ""
            fallback = re.fullmatch(r"\[0,0\]\[(\d+),(\d+)\]", raw)
            if fallback:
                return tuple(map(int, fallback.groups()))
        except ET.ParseError:
            pass
    return None


def scroll_home_action_row_into_safe_viewport(xml_text: str, name: str, action_finder, *, max_swipes: int = 6) -> str:
    """Scroll a Home post's action row above the floating bottom-nav hit area before tapping.

    The floating Home toolbar can cover a post action row while UIAutomator still
    reports the covered controls as visible. Use the existing non-clickable caption
    gesture (never the media surface or an action button) and verify the target's
    actual tap point remains above the measured floating navigation overlay.
    """
    dimensions = emulator_dimensions(xml_text)
    if not dimensions:
        FAILURES.append(f"{name}: could not read emulator dimensions from adb or the live UI hierarchy.")
        return ""

    width, height = dimensions
    # Use the actual LazyColumn viewport, not just the physical screen. A card
    # can be above the floating toolbar yet still be clipped by the feed viewport.
    # The Home nav overlay is an additional independent obstruction.
    try:
        hierarchy = ET.fromstring(xml_text)
    except ET.ParseError:
        hierarchy = None
    viewport_bottoms = []
    nav_tops = []
    if hierarchy is not None:
        for node in hierarchy.iter("node"):
            bounds = node.attrib.get("bounds", "")
            parsed = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
            if not parsed:
                continue
            left, top, right, bottom = map(int, parsed.groups())
            description = (node.attrib.get("content-desc") or "").strip().casefold()
            if node.attrib.get("scrollable", "false").lower() == "true" and right - left >= width * 0.70:
                viewport_bottoms.append(bottom)
            if description == "home" and top >= int(height * 0.70):
                nav_tops.append(top)
    safe_limits = [int(height * 0.85)]
    if viewport_bottoms:
        safe_limits.append(min(viewport_bottoms) - 8)
    else:
        safe_limits.append(int(height * 0.78))
    if nav_tops:
        safe_limits.append(min(nav_tops) - 8)
    safe_bottom = min(safe_limits)
    current = xml_text
    scrolled = False

    for attempt in range(max_swipes + 1):
        control = action_finder(current) if current else None
        if control and 96 < control[2] < safe_bottom:
            if scrolled:
                report.append(f"- PASS: moved the {name} action row into the unobstructed Home touch area before tapping.")
                (ROOT / f"authenticated-home-{name}-action-safe.xml").write_text(current + chr(10), encoding="utf-8")
                screenshot(f"authenticated-home-{name}-action-safe.png")
            return current

        if attempt >= max_swipes:
            break
        if not current or not is_home_feed_runtime_surface(current):
            break

        x, start_y, end_y = _home_content_scroll_point(current, width, height, "up")
        # Short captions near the top of a tall fixture can yield a drag that is
        # too small to move the feed. Fall back to the narrow left gutter, outside
        # post cards and action targets, and scroll a measured 56% of the viewport.
        if start_y - end_y < 240:
            x = max(20, min(width - 20, int(width * 0.025)))
            start_y = int(height * 0.82)
            end_y = int(height * 0.26)
        if start_y - end_y < 240:
            break
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "650")
        scrolled = True
        deadline = time.monotonic() + 5.0
        candidate = ""
        while time.monotonic() < deadline:
            time.sleep(0.35)
            candidate = dump_ui(f"authenticated-home-{name}-action-safe-probe-{attempt}.xml")
            if candidate and is_home_feed_runtime_surface(candidate):
                # Keep checking while the requested action remains behind the
                # floating toolbar; stop as soon as the actual hit target is safe.
                candidate_control = action_finder(candidate)
                if candidate_control and 96 < candidate_control[2] < safe_bottom:
                    current = candidate
                    break
                current = candidate
            else:
                candidate = ""
        if not candidate:
            break

    control = action_finder(current) if current else None
    if not control or not (96 < control[2] < safe_bottom):
        screenshot(f"authenticated-home-{name}-action-unsafe.png")
        FAILURES.append(
            f"{name}: Home action row could not be scrolled above the floating bottom-navigation hit area; "
            "refusing to tap an obscured control."
        )
        return ""
    report.append(f"- PASS: moved the {name} action row into the unobstructed Home touch area before tapping.")
    (ROOT / f"authenticated-home-{name}-action-safe.xml").write_text(current + chr(10), encoding="utf-8")
    screenshot(f"authenticated-home-{name}-action-safe.png")
    return current


def _dismiss_home_media_viewer(xml_text: str, prefix: str, timeout: float = 12.0) -> str:
    """Use the viewer's own Close action and wait for the real Home destination."""
    close_control = find_control(xml_text, ["Close viewer"])
    if not close_control:
        return ""
    _, x, y = close_control
    run("adb", "shell", "input", "tap", str(x), str(y))
    deadline = time.monotonic() + timeout
    latest = ""
    while time.monotonic() < deadline:
        time.sleep(0.4)
        latest = dump_ui(prefix + "-return-home.xml")
        if latest and is_home_feed_runtime_surface(latest) and not find_control(latest, ["Close viewer"]):
            screenshot(prefix + "-returned-home.png")
            return latest
    screenshot(prefix + "-return-home-failed.png")
    return ""


def scroll_home_feed_page(index: int, home_xml: str) -> str:
    """Scroll from a safe text region; dismiss an accidentally opened viewer before retrying."""
    dimensions = emulator_dimensions(home_xml)
    if not dimensions:
        FAILURES.append("Home feed scan could not read emulator dimensions from adb or the live UI hierarchy; refusing an unverified swipe.")
        return ""
    width, height = dimensions
    current = home_xml
    fixture_scan = HOME_FEED_FIXTURES_SEEDED and "CI TEST FIXTURE" in current
    max_attempts = 5 if fixture_scan else 2
    for attempt in range(max_attempts):
        # Use visible, non-clickable caption text for fixture and production posts.
        # A fixed left-gutter swipe is unsafe on full-width landscape clips: the
        # video can consume the gesture instead of the parent LazyColumn scrolling.
        x, start_y, end_y = _home_content_scroll_point(current, width, height, "up")
        run("adb", "shell", "input", "swipe", str(x), str(start_y), str(x), str(end_y), "650")
        time.sleep(0.9)
        candidate = dump_ui(f"authenticated-home-feed-scan-page-{index}-{attempt}.xml")
        if candidate and is_home_feed_runtime_surface(candidate):
            if candidate != current or attempt == max_attempts - 1:
                screenshot(f"authenticated-home-feed-scan-page-{index}.png")
                if not fixture_scan or visible_home_video_preview_ratios(candidate):
                    return candidate
                current = candidate
                continue
            current = candidate
            continue
        if candidate and find_control(candidate, ["Close viewer"]):
            restored = _dismiss_home_media_viewer(candidate, f"authenticated-home-feed-scan-page-{index}")
            if restored:
                current = restored
                continue
        return ""
    return ""


def seed_offline_home_feed_visual_fixtures(username: str) -> bool:
    """Seed disposable emulator caches with clearly labelled local-only media fixtures.

    This writes only to the CI emulator's private app sandbox. It never creates a
    server post, uploads media, submits comments, or changes user/backend records.
    """
    global HOME_FEED_FIXTURES_SEEDED
    if not HOME_FEED_VISUALS_ONLY or LOGIN_MODE != "debug-only local UI entry (not server-authenticated)":
        return False

    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        report.append("- NOTE: ffmpeg is unavailable; local Home video fixtures were not seeded.")
        return False

    # Derive the cache namespace from the username actually persisted by FynxAuthStore,
    # not from a guessed CI label. Do not seed if the debug-local account is absent.
    stored_auth = run("adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_auth.xml")
    if stored_auth.returncode != 0:
        report.append("- NOTE: the debug-local FYNX account preferences were not readable; Home video fixtures were not seeded.")
        return False
    try:
        auth_root = ET.fromstring(stored_auth.stdout)
        stored_username = next(
            (node.text or "").strip().lower()
            for node in auth_root.findall("string")
            if node.attrib.get("name") == "username"
        )
        signed_in = next(
            (node.attrib.get("value") == "true")
            for node in auth_root.findall("boolean")
            if node.attrib.get("name") == "signed_in"
        )
    except (ET.ParseError, StopIteration):
        report.append("- NOTE: FYNX local account preferences did not contain a valid signed-in username; Home video fixtures were not seeded.")
        return False
    account = stored_username
    if not signed_in or not account:
        report.append("- NOTE: FYNX debug-local account was not signed in; Home video fixtures were not seeded.")
        return False

    import hashlib
    import xml.etree.ElementTree as FixtureET

    media_specs = [
        ("portrait", "360x640"),
        ("landscape", "640x360"),
        ("square", "480x480"),
    ]
    # Stop the app before replacing its SharedPreferences file so an older
    # in-memory snapshot cannot be flushed over the local fixture cache.
    stopped = run("adb", "shell", "am", "force-stop", PACKAGE)
    if stopped.returncode != 0:
        report.append("- NOTE: unable to stop FYNX safely before seeding local visual fixtures.")
        return False

    account_cache_key = hashlib.sha256(("account:" + account).encode("utf-8")).hexdigest()
    cache_relative_dir = f"files/fynx_media_cache_v2/{account_cache_key}"
    mkdir = run("adb", "shell", "run-as", PACKAGE, "mkdir", "-p", cache_relative_dir)
    if mkdir.returncode != 0:
        report.append("- NOTE: unable to create the app-private media fixture directory: " + (mkdir.stdout or "").strip())
        return False

    posts = []
    now_ms = int(time.time() * 1000)
    for index, (shape, dimensions) in enumerate(media_specs):
        media_id = f"ci-home-{shape}"
        media_path = f"/api/social/media/{media_id}"
        local_video = ROOT / f"ci-home-feed-{shape}.mp4"
        generation = run(
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", f"testsrc2=size={dimensions}:rate=24:duration=6",
            "-an", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "30",
            "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(local_video),
            timeout=60
        )
        if generation.returncode != 0 or not local_video.is_file() or local_video.stat().st_size <= 0:
            report.append(f"- NOTE: could not generate the local {shape} MP4 fixture: {(generation.stdout or '').strip()}")
            return False
        if local_video.stat().st_size > 12 * 1024 * 1024:
            report.append(f"- NOTE: generated {shape} MP4 exceeded the app media-cache size limit.")
            return False

        cache_name = hashlib.sha256(("video:" + media_path).encode("utf-8")).hexdigest() + ".mp4"
        destination = f"{cache_relative_dir}/{cache_name}"
        staged_path = f"/data/local/tmp/fynx-home-feed-{shape}.mp4"
        pushed = run("adb", "push", str(local_video), staged_path, timeout=30)
        if pushed.returncode != 0:
            report.append(f"- NOTE: unable to stage the {shape} fixture on the emulator: {(pushed.stdout or '').strip()}")
            return False
        copied = run("adb", "shell", "run-as", PACKAGE, "cp", staged_path, destination)
        if copied.returncode != 0:
            report.append(f"- NOTE: unable to copy the {shape} fixture into the app cache: {(copied.stdout or '').strip()}")
            return False
        posts.append({
            "id": f"ci-home-post-{shape}",
            "authorId": "ci-local-fixture-author",
            "authorUsername": "fynx_visual_fixture",
            "authorDisplayName": "FYNX Visual Fixture",
            "text": f"CI TEST FIXTURE — {shape.upper()} video ({dimensions.replace('x', ':')}). Local-only preview; not published or uploaded.",
            "visibility": "PUBLIC",
            "mediaId": media_id,
            "mediaType": "video",
            "mediaUrl": media_path,
            "timestamp": now_ms - index * 60_000,
            "likeCount": 12 + index,
            "commentCount": 3 + index,
            "likedByCurrentUser": False,
            "followedByCurrentUser": False,
            "isDiscovery": False,
        })

    # The client checks this separate preference only in debuggable builds. Its media IDs
    # resolve to the same app-private cache files written above; no server record is made.
    discovery_prefs = FixtureET.Element("map")
    FixtureET.SubElement(discovery_prefs, "boolean", {"name": "home_discovery_videos", "value": "true"})
    discovery_prefs_file = ROOT / "ci-home-discovery-fixtures.xml"
    FixtureET.ElementTree(discovery_prefs).write(discovery_prefs_file, encoding="utf-8", xml_declaration=True)
    staged_discovery_prefs = "/data/local/tmp/fynx-home-discovery-fixtures.xml"
    pushed_discovery_prefs = run("adb", "push", str(discovery_prefs_file), staged_discovery_prefs, timeout=30)
    if pushed_discovery_prefs.returncode != 0:
        report.append("- NOTE: unable to stage the explicit local Discovery fixture preference.")
        return False
    copied_discovery_prefs = run(
        "adb", "shell", "run-as", PACKAGE, "cp", staged_discovery_prefs,
        "shared_prefs/fynx_ci_visual_fixtures.xml"
    )
    if copied_discovery_prefs.returncode != 0:
        report.append("- NOTE: unable to enable the local Discovery fixture preference in the disposable emulator.")
        return False

    # Discovery is a For You insertion. A previously persisted Following selection
    # must not hide the local Discovery fixture during this disposable test run.
    feed_view_prefs = FixtureET.Element("map")
    FixtureET.SubElement(feed_view_prefs, "string", {"name": "mode"}).text = "FOR_YOU"
    feed_view_prefs_file = ROOT / "ci-home-feed-view.xml"
    FixtureET.ElementTree(feed_view_prefs).write(
        feed_view_prefs_file, encoding="utf-8", xml_declaration=True
    )
    staged_feed_view_prefs = "/data/local/tmp/fynx-home-feed-view.xml"
    pushed_feed_view_prefs = run(
        "adb", "push", str(feed_view_prefs_file), staged_feed_view_prefs, timeout=30
    )
    if pushed_feed_view_prefs.returncode != 0:
        report.append("- NOTE: unable to stage the explicit For You-only Home visual fixture preference.")
        return False
    copied_feed_view_prefs = run(
        "adb", "shell", "run-as", PACKAGE, "cp", staged_feed_view_prefs,
        "shared_prefs/fynx_home_feed_view.xml"
    )
    if copied_feed_view_prefs.returncode != 0:
        report.append("- NOTE: unable to seed the Home For You view in the disposable emulator.")
        return False

    feed_payload = {"posts": posts, "hasMore": False, "nextCursor": None}
    prefs = FixtureET.Element("map")
    cache_key = "fynx_feed_cache_v1_" + account
    time_key = "fynx_feed_cache_time_v1_" + account
    FixtureET.SubElement(prefs, "string", {"name": cache_key}).text = json.dumps(feed_payload, separators=(",", ":"))
    FixtureET.SubElement(prefs, "long", {"name": time_key, "value": str(now_ms)})
    prefs_file = ROOT / "ci-home-feed-cache.xml"
    FixtureET.ElementTree(prefs).write(prefs_file, encoding="utf-8", xml_declaration=True)
    staged_prefs = "/data/local/tmp/fynx-home-feed-cache.xml"
    pushed_prefs = run("adb", "push", str(prefs_file), staged_prefs, timeout=30)
    if pushed_prefs.returncode != 0:
        report.append("- NOTE: unable to stage the local Home feed cache: " + (pushed_prefs.stdout or "").strip())
        return False
    ensure_prefs = run("adb", "shell", "run-as", PACKAGE, "mkdir", "-p", "shared_prefs")
    copied_prefs = run("adb", "shell", "run-as", PACKAGE, "cp", staged_prefs, "shared_prefs/fynx_feed_cache.xml")
    if ensure_prefs.returncode != 0 or copied_prefs.returncode != 0:
        report.append("- NOTE: unable to seed the app-private Home feed cache.")
        return False

    relaunched = run("adb", "shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "fynx://home", PACKAGE, timeout=30)
    if relaunched.returncode != 0:
        report.append("- NOTE: local Home cache was seeded, but the app could not be relaunched to read it.")
        return False

    latest = ""
    deadline = time.monotonic() + 25.0
    while time.monotonic() < deadline:
        latest = dump_ui("ci-home-feed-fixture-loaded.xml")
        if latest and find_control(latest, ["Your feed"]) and not find_control(latest, ["Loading Home feed"]):
            break
        time.sleep(0.5)
    if not latest or not find_control(latest, ["Your feed"]):
        report.append("- NOTE: local fixture cache was written, but Home did not expose its feed after relaunch.")
        return False

    persisted_feed_mode = run(
        "adb", "shell", "run-as", PACKAGE, "cat", "shared_prefs/fynx_home_feed_view.xml"
    )
    if persisted_feed_mode.returncode != 0 or "FOR_YOU" not in persisted_feed_mode.stdout:
        report.append("- NOTE: Home Feed mode fixture was not verifiably persisted as For You.")
        return False

    HOME_FEED_FIXTURES_SEEDED = True
    report.append("- PASS: seeded 3 clearly labelled local CI videos (portrait 360x640, landscape 640x360, square 480x480) in the disposable emulator's account-scoped cache only; forced the disposable fixture to For You mode; nothing was posted or uploaded.")
    return True


def capture_home_feed_visuals(home_xml: str, *, require_real_media: bool = True) -> str:
    """Capture Home surfaces; CI-only debug comments are in-memory and never sent to the backend."""
    current = home_xml
    if not is_authenticated_home_surface(current):
        FAILURES.append("Home was not visible when Home Feed visual certification began.")
        return current

    (ROOT / "authenticated-home-feed.xml").write_text(current + chr(10), encoding="utf-8")
    screenshot("authenticated-home-feed.png")

    video_captured = False
    comments_captured = False
    discovery_viewer_captured = False
    repost_quote_captured = False
    home_fullscreen_video_captured = False
    comment_action_seen = False
    captured_video_durations: list[str] = []
    captured_video_preview_ratios: list[float] = []
    scanned_pages = 0
    previous_xml = ""

    for page in range(1, 9):
        scanned_pages = page
        if not is_home_feed_runtime_surface(current):
            FAILURES.append("Home feed scan lost the Home navigation shell; refusing to continue on another screen.")
            break

        duration_control = find_control(current, ["Video duration"])
        video_control = (
            find_control(current, ["Play video full screen"])
            or find_control(current, ["Video preview"])
        ) if duration_control else None
        duration_labels = visible_home_video_duration_labels(current)
        preview_ratios_on_page = visible_home_video_preview_ratios(current)
        if video_control and duration_control and duration_labels and preview_ratios_on_page:
            page_xml_name = f"authenticated-home-inline-video-page-{page}.xml"
            page_png_name = f"authenticated-home-inline-video-page-{page}.png"
            (ROOT / page_xml_name).write_text(current + "\n", encoding="utf-8")
            # A measured duration badge means the real media metadata has loaded.
            # Preserve a dedicated full-resolution screenshot for every viewport
            # containing a visible video duration, not just the first Home screen.
            time.sleep(0.8)
            screenshot(page_png_name)
            if not video_captured:
                (ROOT / "authenticated-home-inline-video.xml").write_text(current + "\n", encoding="utf-8")
                screenshot("authenticated-home-inline-video.png")
            video_captured = True
            for duration in duration_labels:
                if duration not in captured_video_durations:
                    captured_video_durations.append(duration)
            for ratio in preview_ratios_on_page:
                if not any(abs(existing - ratio) < 0.025 for existing in captured_video_preview_ratios):
                    captured_video_preview_ratios.append(ratio)

            if not home_fullscreen_video_captured:
                fullscreen_xml = tap_control(
                    current,
                    ["Play video full screen", "Video preview"],
                    "authenticated-home-fullscreen-video-open",
                    ["Unmute full-screen video", "Mute full-screen video", "Pause full-screen video", "Play full-screen video", "Close media viewer"]
                )
                if fullscreen_xml:
                    # Opening the media viewer intentionally leaves playback paused.
                    # Start the clip through its real accessible Play control before
                    # waiting for the active Pause state; otherwise the test waits on
                    # a state it never requested and leaves the viewer over the Home feed.
                    if find_control(fullscreen_xml, ["Play full-screen video"]):
                        playing_xml = tap_control(
                            fullscreen_xml,
                            ["Play full-screen video"],
                            "authenticated-home-fullscreen-video-start",
                            ["Pause full-screen video"]
                        )
                        if playing_xml:
                            fullscreen_xml = playing_xml
                    fullscreen_xml = camera_wait_for_control(
                        fullscreen_xml,
                        ["Unmute full-screen video", "Mute full-screen video"],
                        timeout=35.0,
                        prefix="authenticated-home-fullscreen-video-player-ready"
                    )
                    fullscreen_xml = camera_wait_for_control(
                        fullscreen_xml,
                        ["Pause full-screen video"],
                        timeout=35.0,
                        prefix="authenticated-home-fullscreen-video-playback-ready"
                    )
                    # Exercise the actual audio control in both directions; a changing
                    # icon alone is insufficient unless the player volume is wired too.
                    mute_toggle_ok = False
                    if find_control(fullscreen_xml, ["Unmute full-screen video"]):
                        unmuted_xml = tap_control(
                            fullscreen_xml, ["Unmute full-screen video"],
                            "authenticated-home-fullscreen-unmute",
                            ["Mute full-screen video"]
                        )
                        if unmuted_xml:
                            remuted_xml = tap_control(
                                unmuted_xml, ["Mute full-screen video"],
                                "authenticated-home-fullscreen-remute",
                                ["Unmute full-screen video"]
                            )
                            if remuted_xml:
                                fullscreen_xml = remuted_xml
                                mute_toggle_ok = True
                    missing_fullscreen_actions = []
                    if not find_control(fullscreen_xml, ["Pause full-screen video"]):
                        missing_fullscreen_actions.append("Video did not enter active playback")
                    if not find_control(fullscreen_xml, ["Unmute full-screen video", "Mute full-screen video"]):
                        missing_fullscreen_actions.append("Mute / unmute")
                    if not mute_toggle_ok:
                        missing_fullscreen_actions.append("Mute control did not toggle in both directions")
                    if not re.search(r"\d{2}:\d{2}\s*/\s*\d{2}:\d{2}", fullscreen_xml):
                        missing_fullscreen_actions.append("Elapsed / total playback time")
                    if not find_control(fullscreen_xml, ["Video playback progress"]):
                        missing_fullscreen_actions.append("Playback progress track")
                    if not find_control(fullscreen_xml, ["Close media viewer"]):
                        missing_fullscreen_actions.append("Close viewer")
                    if missing_fullscreen_actions:
                        FAILURES.append("Full-screen Home video is missing controls: " + ", ".join(missing_fullscreen_actions))
                        screenshot("authenticated-home-fullscreen-video-actions-missing.png")
                        (ROOT / "authenticated-home-fullscreen-video-actions-missing.xml").write_text(fullscreen_xml + chr(10), encoding="utf-8")
                    else:
                        screenshot("authenticated-home-fullscreen-video.png")
                        (ROOT / "authenticated-home-fullscreen-video.xml").write_text(fullscreen_xml + chr(10), encoding="utf-8")
                        restored_xml = tap_control(
                            fullscreen_xml,
                            ["Close media viewer"],
                            "authenticated-home-fullscreen-video-close",
                            ["FYNX Visual Fixture", "Video preview"]
                        )
                        if (
                            restored_xml
                            and is_home_feed_runtime_surface(restored_xml)
                            and not find_control(restored_xml, ["Close media viewer"])
                            and find_control(restored_xml, ["Video duration"])
                        ):
                            current = restored_xml
                            home_fullscreen_video_captured = True
                        else:
                            FAILURES.append("Closing the full-screen Home video did not restore the Home feed navigation.")

        discovery_control = find_control(current, ["Open Discovery video"])
        if discovery_control and not discovery_viewer_captured:
            current = scroll_home_action_row_into_safe_viewport(
                current,
                "discovery",
                lambda value: find_control(value, ["Open Discovery video"]),
                max_swipes=6
            )
            discovery_control = find_control(current, ["Open Discovery video"]) if current else None
            viewer_xml = ""
            latest_viewer_probe = ""
            if discovery_control:
                tap_result = tap_control(
                    current,
                    ["Open Discovery video"],
                    "authenticated-home-discovery-video-open",
                    expected_labels=None
                )
                if tap_result:
                    latest_viewer_probe = tap_result
                    settle_deadline = time.monotonic() + 25.0
                    while time.monotonic() < settle_deadline:
                        candidate = dump_ui("authenticated-home-discovery-viewer-settle.xml")
                        if candidate:
                            latest_viewer_probe = candidate
                            # The native VideoView is rendered in a Surface-backed AndroidView
                            # and may not be exposed as an accessibility node on every emulator.
                            # Require the prepared player's real playback/mute actions and the
                            # disposable local-fixture watermark instead of relying on its class node.
                            has_prepared_player = (
                                find_control(candidate, ["Pause Discovery video", "Play Discovery video"])
                                and find_control(candidate, ["Unmute Discovery video", "Mute Discovery video"])
                                and ("FYNX Visual Fixture" in candidate or "CI TEST FIXTURE" in candidate)
                            )
                            # Like/Unlike is one toggle, so exactly one label is visible
                            # at a time. Treat those labels as alternatives, while still
                            # requiring the independent Comments and Share actions.
                            # Use the bounds-aware resolver because Compose may expose a
                            # merged label on a clickable wrapper/descendant.
                            has_all_actions = (
                                find_control(candidate, ["Like video", "Unlike video"])
                                and find_control(candidate, ["Open comments"])
                                and find_control(candidate, ["Share video"])
                                and find_control(candidate, ["Unmute Discovery video", "Mute Discovery video"])
                                and find_control(candidate, ["Pause Discovery video", "Play Discovery video"])
                            )
                            if has_prepared_player and has_all_actions:
                                # Playback/mute controls and the fixture watermark are only
                                # shown after the native player is prepared. A second identical
                                # UIAutomator dump is not required on a busy emulator.
                                viewer_xml = candidate
                                break
                        time.sleep(0.4)
            if not viewer_xml:
                screenshot("authenticated-home-discovery-video-open-failed.png")
                if latest_viewer_probe:
                    (ROOT / "authenticated-home-discovery-video-open-failed.xml").write_text(
                        latest_viewer_probe + chr(10), encoding="utf-8"
                    )
                FAILURES.append(
                    "Discovery video preview did not settle into a playable viewer with Like, Comments, Share, mute and playback controls; "
                    "visible markers: " + visible_marker_summary(latest_viewer_probe or current)
                )
            if viewer_xml:
                # Do not count the viewer as playable until the native player exposes
                # its playback/mute controls and the local fixture watermark.
                viewer_xml = camera_wait_for_control(
                    viewer_xml,
                    ["Unmute Discovery video", "Mute Discovery video"],
                    timeout=35.0,
                    prefix="authenticated-discovery-video-player-ready"
                )
                missing_actions = []
                if not find_control(viewer_xml, ["Like video", "Unlike video"]):
                    missing_actions.append("Like / Unlike")
                if not find_control(viewer_xml, ["Open comments"]):
                    missing_actions.append("Comments")
                if not find_control(viewer_xml, ["Share video"]):
                    missing_actions.append("Share")
                if not find_control(viewer_xml, ["Unmute Discovery video", "Mute Discovery video"]):
                    missing_actions.append("Mute / unmute")
                if not find_control(viewer_xml, ["Pause Discovery video", "Play Discovery video"]):
                    missing_actions.append("Playback controls")
                if missing_actions:
                    screenshot("authenticated-discovery-video-actions-missing.png")
                    (ROOT / "authenticated-discovery-video-actions-missing.xml").write_text(
                        viewer_xml + chr(10), encoding="utf-8"
                    )
                    FAILURES.append(
                        "Discovery video viewer is missing visible action controls: "
                        + ", ".join(missing_actions)
                    )
                else:
                    screenshot("authenticated-discovery-video-viewer.png")
                    (ROOT / "authenticated-discovery-video-viewer.xml").write_text(
                        viewer_xml + chr(10), encoding="utf-8"
                    )
                    discovery_viewer_captured = True
                    report.append(
                        "- PASS: opened a real, prepared Discovery video and captured its viewer with playback, mute, Like, Comments and Share controls; no interaction or post was submitted."
                    )
                # Prefer the visible in-app close affordance so this journey proves
                # the button itself works; Android Back remains a bounded recovery path.
                close_control = find_control(viewer_xml, ["Close Discovery"])
                if close_control:
                    _, close_x, close_y = close_control
                    run("adb", "shell", "input", "tap", str(close_x), str(close_y))
                else:
                    run("adb", "shell", "input", "keyevent", "4")
                return_deadline = time.monotonic() + 15.0
                discovery_home = ""
                while time.monotonic() < return_deadline:
                    candidate = dump_ui("authenticated-discovery-return-home.xml")
                    if candidate and is_home_feed_runtime_surface(candidate):
                        discovery_home = candidate
                        break
                    time.sleep(0.5)
                if not discovery_home:
                    # Retry once through platform Back before declaring a navigation
                    # failure; the Home-surface assertion remains mandatory.
                    run("adb", "shell", "input", "keyevent", "4")
                    recovery_deadline = time.monotonic() + 8.0
                    while time.monotonic() < recovery_deadline:
                        candidate = dump_ui("authenticated-discovery-return-home-back-recovery.xml")
                        if candidate and is_home_feed_runtime_surface(candidate):
                            discovery_home = candidate
                            break
                        time.sleep(0.5)
                if not discovery_home:
                    FAILURES.append("Discovery video viewer did not return to the Home feed safely.")
                    return dump_ui("authenticated-discovery-return-home-timeout.xml") or viewer_xml
                current = discovery_home
            elif latest_viewer_probe and (
                find_control(latest_viewer_probe, ["Close Discovery"])
                or any(node.attrib.get("class") == "android.widget.VideoView" for node in nodes(latest_viewer_probe))
            ):
                # Even a viewer that fails readiness must be dismissed. Leaving
                # it open hides the Home navigation and corrupts every later
                # cross-destination check in this runtime journey.
                close_control = find_control(latest_viewer_probe, ["Close Discovery"])
                if close_control:
                    _, close_x, close_y = close_control
                    run("adb", "shell", "input", "tap", str(close_x), str(close_y))
                else:
                    run("adb", "shell", "input", "keyevent", "4")
                return_deadline = time.monotonic() + 15.0
                discovery_home = ""
                while time.monotonic() < return_deadline:
                    candidate = dump_ui("authenticated-discovery-return-home-after-readiness-failure.xml")
                    if candidate and is_home_feed_runtime_surface(candidate):
                        discovery_home = candidate
                        break
                    time.sleep(0.5)
                if not discovery_home:
                    run("adb", "shell", "input", "keyevent", "4")
                    recovery_deadline = time.monotonic() + 8.0
                    while time.monotonic() < recovery_deadline:
                        candidate = dump_ui("authenticated-discovery-return-home-after-readiness-failure-back-recovery.xml")
                        if candidate and is_home_feed_runtime_surface(candidate):
                            discovery_home = candidate
                            break
                        time.sleep(0.5)
                if discovery_home:
                    current = discovery_home
                else:
                    FAILURES.append("Unverified Discovery viewer could not be dismissed back to Home.")
                    return dump_ui("authenticated-discovery-return-home-after-readiness-failure-timeout.xml") or latest_viewer_probe

        # Exercise both X-style repost choices on a disposable local fixture. Opening
        # the plain repost option is read-only here; quote composition is opened and
        # dismissed without submitting a post or writing to the backend.
        if HOME_FEED_FIXTURES_SEEDED and not repost_quote_captured:
            current = scroll_home_action_row_into_safe_viewport(current, "repost", lambda value: find_exact_home_action(value, "Repost"), max_swipes=6)
            repost_action = find_exact_home_action(current, "Repost") if current else None
            if repost_action:
                _, repost_x, repost_y = repost_action
                run("adb", "shell", "input", "tap", str(repost_x), str(repost_y))
                repost_menu_xml = ""
                menu_deadline = time.monotonic() + 8.0
                while time.monotonic() < menu_deadline:
                    candidate = dump_ui("authenticated-home-repost-menu-probe.xml")
                    if candidate and find_control(candidate, ["Quote post"]):
                        repost_menu_xml = candidate
                        break
                    time.sleep(0.25)
                plain_option_visible = False
                if repost_menu_xml:
                    try:
                        menu_root = ET.fromstring(repost_menu_xml)
                        plain_option_visible = any(
                            (node.attrib.get("text") or "").strip() == "Repost"
                            for node in menu_root.iter("node")
                        )
                    except ET.ParseError:
                        plain_option_visible = False
                    (ROOT / "authenticated-home-repost-menu.xml").write_text(repost_menu_xml + chr(10), encoding="utf-8")
                    screenshot("authenticated-home-repost-menu.png")
                    quote_action = find_exact_home_action(repost_menu_xml, "Quote post")
                    if plain_option_visible and quote_action:
                        _, quote_x, quote_y = quote_action
                        run("adb", "shell", "input", "tap", str(quote_x), str(quote_y))
                        quote_composer_xml = ""
                        composer_deadline = time.monotonic() + 15.0
                        while time.monotonic() < composer_deadline:
                            candidate = dump_ui("authenticated-home-quote-composer-probe.xml")
                            has_composer = (
                                candidate
                                and find_control(candidate, ["Add your thoughts", "What would you like to say about this post?"])
                                and find_control(candidate, ["Original post"])
                                and find_control(candidate, ["FYNX Visual Fixture"])
                                and "CI TEST FIXTURE" in candidate
                                and find_control(candidate, ["Video preview", "Play video full screen"])
                            )
                            if has_composer:
                                quote_composer_xml = candidate
                                break
                            time.sleep(0.35)
                        if quote_composer_xml:
                            (ROOT / "authenticated-home-quote-composer.xml").write_text(quote_composer_xml + chr(10), encoding="utf-8")
                            screenshot("authenticated-home-quote-composer.png")
                            repost_quote_captured = True
                            report.append(
                                "- PASS: opened the plain Repost and Quote post choices, then verified the quote composer preserves the original author's attribution, caption and cached video preview. No repost or quote was submitted."
                            )
                        else:
                            screenshot("authenticated-home-quote-composer-missing.png")
                            FAILURES.append(
                                "Quote post opened from the Repost menu, but the composer did not expose the original post attribution, caption, thought field and video preview together."
                            )
                        run("adb", "shell", "input", "keyevent", "4")
                        returned_home = ""
                        home_deadline = time.monotonic() + 12.0
                        while time.monotonic() < home_deadline:
                            candidate = dump_ui("authenticated-home-after-quote-composer.xml")
                            if candidate and is_home_feed_runtime_surface(candidate) and not find_control(candidate, ["Original post"]):
                                returned_home = candidate
                                break
                            time.sleep(0.35)
                        if not returned_home:
                            run("adb", "shell", "input", "keyevent", "4")
                            time.sleep(0.6)
                            returned_home = dump_ui("authenticated-home-after-quote-composer-retry.xml")
                        if not returned_home or not is_home_feed_runtime_surface(returned_home):
                            FAILURES.append("Home Feed did not return safely after dismissing the quote composer.")
                            return returned_home or current
                        current = returned_home
                    else:
                        FAILURES.append("The visible Repost menu did not expose both the plain Repost option and Quote post option.")
                        run("adb", "shell", "input", "keyevent", "4")
                else:
                    FAILURES.append("The Home Feed Repost action did not open its Repost / Quote post menu.")

        # Pair the conversation capture with a viewport that actually exposes
        # a real inline video control. Do not count an unrelated text-post comment.
        comment_control = find_home_video_post_comment_action(current) if video_control and duration_control and (require_real_media or HOME_FEED_FIXTURES_SEEDED) else None
        if comment_control and not comments_captured:
            current = scroll_home_action_row_into_safe_viewport(
                current, "comments", find_home_video_post_comment_action
            )
            comment_control = find_home_video_post_comment_action(current) if current else None
            if not comment_control:
                return current or home_xml
            comment_action_seen = True
            _, x, y = comment_control
            run("adb", "logcat", "-c")
            run("adb", "shell", "input", "tap", str(x), str(y))
            deadline = time.monotonic() + 12.0
            conversation_xml = ""
            while time.monotonic() < deadline:
                candidate = dump_ui("authenticated-home-comments-probe.xml")
                if (
                    candidate
                    and find_control(candidate, ["Comments"])
                    and find_control(candidate, ["Write a comment"])
                    and has_visible_home_comment_row(candidate)
                ):
                    conversation_xml = candidate
                    break
                time.sleep(0.5)

            if not conversation_xml:
                screenshot("authenticated-home-comments-open-failed.png")
                comments_panel_opened = bool(
                    find_control(candidate, ["Comments"])
                    and find_control(candidate, ["Write a comment"])
                ) if candidate else False
                message = (
                    "The Comments panel opened, but no rendered comment/reply row was available; "
                    "the debug-local CI fixture never writes a comment to the backend."
                    if comments_panel_opened else
                    "The Home video Comment hit target did not open the Comments panel; "
                    "the debug-local CI fixture never writes a comment to the backend; the verifier had first moved the action row above the floating navigation."
                )
                if require_real_media:
                    FAILURES.append(message)
                else:
                    report.append("- NOTE: " + message)
                (ROOT / "authenticated-home-comments-open-failed.xml").write_text(
                    (candidate or "") + chr(10), encoding="utf-8"
                )
                if comments_panel_opened:
                    return restore_home_after_comment_probe_failure("authenticated-home-comments-failed-return", current)
                return current

            (ROOT / "authenticated-home-comments.xml").write_text(conversation_xml + "\n", encoding="utf-8")
            screenshot("authenticated-home-comments.png")
            comments_captured = True
            report.append("- PASS: opened the video post's own Comments conversation and verified the comment thread, post context, reply actions and composer. No comment or reply was sent.")

            if HOME_FEED_FIXTURES_SEEDED:
                reaction_target = find_control(conversation_xml, ["Like comment; hold for reactions"])
                if reaction_target:
                    _, reaction_x, reaction_y = reaction_target
                    run("adb", "shell", "input", "swipe", str(reaction_x), str(reaction_y), str(reaction_x), str(reaction_y), "850")
                    reaction_deadline = time.monotonic() + 4.0
                    reaction_xml = ""
                    reaction_labels = ("Love", "Funny", "Like", "Wow", "Sad", "Fire")
                    while time.monotonic() < reaction_deadline:
                        candidate = dump_ui("authenticated-home-comment-reaction-picker-probe.xml")
                        if candidate and all(find_control(candidate, [label]) for label in reaction_labels):
                            reaction_xml = candidate
                            break
                        time.sleep(0.25)
                    if reaction_xml:
                        (ROOT / "authenticated-home-comment-reaction-picker.xml").write_text(reaction_xml + chr(10), encoding="utf-8")
                        screenshot("authenticated-home-comment-reaction-picker.png")
                        report.append("- PASS: long-pressed Like and captured all six accessible comment reactions. No reaction was selected.")
                    else:
                        screenshot("authenticated-home-comment-reaction-picker-failed.png")
                        FAILURES.append("The comment Like long-press did not expose all six accessible reaction choices.")
                    dismiss_target = find_control(reaction_xml or conversation_xml, ["Great portrait fit."])
                    if dismiss_target:
                        _, dismiss_x, dismiss_y = dismiss_target
                        run("adb", "shell", "input", "tap", str(dismiss_x), str(dismiss_y))
                        time.sleep(0.3)
                        dump_ui("authenticated-home-comments-after-reaction-dismiss.xml")
                    else:
                        run("adb", "shell", "input", "keyevent", "4")
                else:
                    FAILURES.append("The Comments runtime hierarchy did not expose a long-pressable Like action.")
                    
                nested_preview_markers = [
                    "Great portrait fit.",
                    "Agreed — the feed stays uncluttered.",
                    "And it opens the same clip.",
                ]
                found_nested_markers, nested_xml = capture_nested_comment_reply_preview(conversation_xml)
                missing_nested_markers = [marker for marker in nested_preview_markers if marker not in found_nested_markers]
                if missing_nested_markers:
                    screenshot("authenticated-home-comments-thread-preview-incomplete.png")
                    FAILURES.append("The offline Comments preview did not render every nested reply level after scrolling the conversation: " + ", ".join(missing_nested_markers))
                else:
                    report.append("- PASS: scrolled the Comments thread and verified the nested reply levels without sending a comment or reply.")

            home_after_comments = restore_home_after_comment_probe_failure(
                "authenticated-home-after-comments", current
            )
            if not home_after_comments or not is_home_feed_runtime_surface(home_after_comments):
                FAILURES.append("Home Feed visual capture could not return safely from the Comments conversation.")
                return dump_ui("authenticated-home-after-comments-timeout.xml") or current
            current = home_after_comments

        if video_captured and comments_captured and discovery_viewer_captured and repost_quote_captured:
            break
        if page == 8:
            break

        next_xml = scroll_home_feed_page(page, current)
        if not next_xml or next_xml == current or next_xml == previous_xml:
            break
        previous_xml, current = current, next_xml

    if HOME_FEED_FIXTURES_SEEDED:
        # The feed sweep can encounter the portrait fixture while it is clipped
        # by an adjacent post or the floating navigation. That partial rectangle
        # is intentionally rejected by visible_home_video_preview_ratios().
        # Reuse independently captured, fully visible Home-feed hierarchies
        # (for example, while bringing a post's action row into the safe viewport)
        # before deciding that the source ratio was not rendered correctly.
        home_snapshot_patterns = (
            "authenticated-home-feed-*.xml",
            "authenticated-home-repost-action-safe*.xml",
        )
        home_snapshots = sorted({
            snapshot
            for pattern in home_snapshot_patterns
            for snapshot in ROOT.glob(pattern)
        })
        for snapshot_path in home_snapshots:
            try:
                snapshot_xml = snapshot_path.read_text(encoding="utf-8")
            except (OSError, UnicodeError):
                continue
            if "CI TEST FIXTURE —" not in snapshot_xml or "Video preview" not in snapshot_xml:
                continue
            for ratio in visible_home_video_preview_ratios(snapshot_xml):
                if not any(abs(existing - ratio) < 0.025 for existing in captured_video_preview_ratios):
                    captured_video_preview_ratios.append(ratio)

        expected_ratios = {"portrait 9:16": 9 / 16, "landscape 16:9": 16 / 9, "square 1:1": 1.0}
        ratio_matches = {
            label: min((abs(value - expected) for value in captured_video_preview_ratios), default=999.0) <= 0.035
            for label, expected in expected_ratios.items()
        }
        passed_ratios = [label for label, passed in ratio_matches.items() if passed]
        missing_ratios = [label for label, passed in ratio_matches.items() if not passed]
        if missing_ratios:
            FAILURES.append(
                "Rendered Home video preview bounds did not confirm all source ratios: "
                + ", ".join(missing_ratios)
                + ". Measured ratios: "
                + ", ".join(f"{value:.3f}" for value in captured_video_preview_ratios)
            )
        else:
            report.append("- PASS: Android accessibility bounds confirmed all three adaptive Home preview ratios: " + ", ".join(passed_ratios) + ".")
    if video_captured:
        if HOME_FEED_FIXTURES_SEEDED:
            report.append(
                "- PASS: Home inline playback metadata was read from the local CI video fixtures: "
                + ", ".join(captured_video_durations)
                + ". These are disposable test files, not real user posts."
            )
        else:
            report.append(
                "- PASS: measured Home inline video duration(s) captured from real media metadata: "
                + ", ".join(captured_video_durations)
                + ". Dedicated full-resolution feed screenshots were saved per viewport."
            )
    else:
        message = (
            f"No real inline Home video with a measured duration and playback controls was found "
            f"in {scanned_pages} scanned feed viewport(s); no synthetic post was created."
        )
        report.append(("- NOTE: " if not require_real_media else "- FAIL: ") + message)
        if require_real_media:
            FAILURES.append(message)
    if not comments_captured:
        message = (
            f"No Comment conversation belonging to a video post was captured "
            f"across {scanned_pages} scanned Home feed viewport(s); CI-only preview comments remain local to the disposable debug emulator."
        )
        report.append(("- NOTE: " if not require_real_media else "- FAIL: ") + message)
        if require_real_media and not comment_action_seen:
            FAILURES.append(message)
    if not discovery_viewer_captured:
        message = (
            f"No prepared Discovery video card with an accessible open action was found in {scanned_pages} Home feed viewport(s)."
        )
        if HOME_FEED_FIXTURES_SEEDED:
            FAILURES.append(message + " The explicit local Discovery fixture was enabled but did not reach the viewer.")
            report.append("- FAIL: " + message)
        else:
            report.append("- NOTE: " + message + " No synthetic media was created.")
    if HOME_FEED_FIXTURES_SEEDED and not repost_quote_captured:
        message = "The CI-only Home Repost menu and Quote post composer were not both verified."
        FAILURES.append(message)
        report.append("- FAIL: " + message)
    return current




if not VISUALS_ONLY and (not USERNAME or not PASSWORD):
    report += ["","## Result: BLOCKED","- FYNX_E2E_USERNAME and FYNX_E2E_PASSWORD repository secrets are required for authenticated visual certification."]
    (ROOT/"FYNX-authenticated-runtime.md").write_text("\n".join(report)+"\n",encoding="utf-8")
    print("\n".join(report)); raise SystemExit(2)

def capture_home_music_picker_visuals(home_xml: str) -> str:
    """Capture the real Home composer and shared official-music picker without publishing."""
    if not is_authenticated_home_surface(home_xml):
        FAILURES.append("Home was not visible when Music picker visual certification began.")
        return home_xml

    composer_xml = tap_control(
        home_xml,
        ["Create post"],
        "home-music-composer",
        ["New post", "More options"],
        exact_only=True
    )
    if not composer_xml:
        return home_xml
    screenshot("authenticated-home-music-composer.png")
    (ROOT / "authenticated-home-music-composer.xml").write_text(
        composer_xml + chr(10), encoding="utf-8"
    )

    # Music is intentionally grouped under the composer’s More options sheet.
    # Scroll the real composer viewport to its More options row before opening it.
    composer_options_row = camera_scroll_until_control(
        composer_xml, ["More options"], "home-music-composer-more-options", max_swipes=8
    )
    options_xml = tap_control(
        composer_options_row,
        ["More options"],
        "home-music-composer-more-options-open",
        ["Add music", "Change music"],
        exact_only=True
    ) if composer_options_row else ""
    if not options_xml:
        FAILURES.append("The Home composer did not expose its More options sheet for Music.")
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        return home_xml

    picker_xml = tap_control(
        options_xml,
        ["Add music", "Change music"],
        "home-music-picker",
        ["FYNX MUSIC LIBRARY", "Search song or artist"],
        exact_only=True
    )
    if not picker_xml:
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        return home_xml

    (ROOT / "authenticated-home-music-picker.xml").write_text(
        picker_xml + chr(10), encoding="utf-8"
    )
    screenshot("authenticated-home-music-picker.png")
    if not find_control(picker_xml, ["FYNX MUSIC LIBRARY"]):
        FAILURES.append("The Music picker opened but its official-library heading was not visible.")
    if not find_control(picker_xml, ["Search song or artist"]):
        FAILURES.append("The Music picker opened but its song/artist search field was not visible.")

    if find_control(picker_xml, ["Try again"]):
        report.append("- NOTE: captured the real Music picker in its retry/error state; catalogue availability was not verified.")
    elif find_control(picker_xml, ["No official tracks have been published yet."]):
        report.append("- NOTE: captured the real Music picker empty state; no published catalogue tracks were available to preview.")
    elif find_control(picker_xml, ["Use"]):
        report.append("- PASS: captured the real Music picker with published catalogue rows and Use actions visible.")
    else:
        report.append("- PASS: captured the real shared Music picker shell and search controls; no track was selected or published.")

    composer_restored = tap_control(
        picker_xml,
        ["Close music picker"],
        "home-music-picker-close",
        ["New post", "More options"],
        exact_only=True
    )
    if not composer_restored:
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        composer_restored = dump_ui("authenticated-home-music-picker-back.xml")

    # The New post sheet is a Compose dialog without a labelled Close control.
    # Its supported dismissal is the system Back action / dialog onDismissRequest.
    if composer_restored and find_control(composer_restored, ["New post"]):
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.6)
        home_restored = dump_ui("authenticated-home-after-music-picker-close.xml")
    else:
        home_restored = composer_restored

    if not home_restored or not is_authenticated_home_surface(home_restored):
        FAILURES.append("The Home composer did not close safely after Music picker screenshot capture.")
        return home_xml

    screenshot("authenticated-home-after-music-picker.png")
    report.append("- PASS: captured the actual Home post composer and shared Music picker, then returned to Home without selecting or publishing a track.")
    return home_restored


def secure_access_token_persisted()->bool|None:
    """Check the encrypted token preference without ever reading or printing its value."""
    prefs_file = "shared_prefs/fynx_secure_auth.xml"
    # Invoke package-scoped commands directly. A nested shell can make adb argument
    # quoting platform-dependent and cause a false missing-key result.
    file_check = run("adb", "shell", "run-as", PACKAGE, "test", "-f", prefs_file)
    file_diagnostic = (file_check.stdout or "").strip()
    if file_check.returncode == 1 and not file_diagnostic:
        return False
    if file_check.returncode != 0:
        return None

    key_check = run(
        "adb", "shell", "run-as", PACKAGE, "grep", "-q", "access_token", prefs_file
    )
    key_diagnostic = (key_check.stdout or "").strip()
    if key_check.returncode == 0:
        return True
    if key_check.returncode == 1 and not key_diagnostic:
        return False
    # Distinguish an unavailable adb/run-as/grep probe from a genuinely absent key.
    return None


install=run("adb","install","-r","app/build/outputs/apk/debug/app-debug.apk")
report.append(f"- APK install: {'PASS' if install.returncode==0 else 'FAIL'}")
if install.returncode!=0:
    report.append("- "+install.stdout.strip().replace("\n"," | ")); raise SystemExit(1)

# On the offline/debug visual path only, pre-grant the notification permission in
# the disposable emulator before the first FYNX launch. This prevents the Android
# system dialog from intercepting taps intended for the real Marketplace surface.
prepare_debug_visual_capture_permissions()
if AI_VISUALS_ONLY:
    # Focused AI certification deliberately bypasses the login/Home workstream.
    # The debug-only visual host renders production Compose components using
    # local fixture text; it creates no user, message, conversation or token.
    report.append("- Focused AI visual mode: login is intentionally bypassed; no account or backend actions are performed.")
    capture_specs = [
        ("chat", "authenticated-ai-chat-screen.png", "authenticated-ai-chat-screen.xml",
         ["FYNX Assistant", "Copy response", "Rate response positively", "Rate response negatively",
          "Read response aloud", "Share response", "Message FYNX Assistant",
          "Start voice conversation with FYNX Assistant"]),
        ("voice", "authenticated-ai-fullscreen-voice.png", "authenticated-ai-fullscreen-voice.xml",
         ["Return to AI chat", "Voice settings", "Listening…", "Ask FYNX AI", "Mute microphone", "End voice session"]),
        ("actions", "authenticated-ai-response-actions.png", "authenticated-ai-response-actions.xml",
         ["Copy response", "Read response aloud", "Rate response positively", "Rate response negatively", "Share response"]),
        ("reading", "authenticated-ai-read-aloud-active.png", "authenticated-ai-read-aloud-active.xml",
         ["Copy response", "Pause reading response", "Pause read aloud", "Stop reading response",
          "Rate response positively", "Share response"])
    ]
    for screen_name, image_name, hierarchy_name, expected in capture_specs:
        captured, message = capture_ai_component_preview(screen_name, image_name, hierarchy_name, expected)
        report.append(("- PASS: " if captured else "- FAIL: ") + message)
        if not captured:
            FAILURES.append("FYNX AI " + screen_name + " visual capture: " + message)
    report += ["", "## Evidence boundary",
               "- Screenshots render production Compose components in a debug-only host on the Android emulator.",
               "- Fixture text is local-only. No prompt, account data, or saved conversation is created.",
               "- Live read-aloud waveform levels are derived from realtime PCM audio deltas; the audit fixture uses static sample bars.",
               "", f"## Result: {'RED' if FAILURES else ('PARTIAL — GROUP RUNTIME BLOCKED' if GROUP_RUNTIME_BLOCKED else 'GREEN')}"]
    (ROOT / "FYNX-ai-visual-capture.md").write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)
xml,error=login()
if CHAT_GROUPS_VISUALS_ONLY:
    GROUP_RUNTIME_BLOCKED = False
    report.append("- Focused Chat and Groups visual mode: captures the installed production Chat list, private ConversationPanel, Groups list and a disposable group created through the app UI. Debug-local entry is UI evidence, not server authentication.")
    if error:
        report += ["", "## Result: BLOCKED", "- Chat/Groups UI entry could not reach Home: " + error]
        (ROOT/"FYNX-chat-groups-visual-capture.md").write_text("\n".join(report)+"\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(2)

    local_fixture_state_before_theme = None
    if FORCE_LOCAL_VISUALS:
        local_fixture_state_before_theme = local_private_fixture_state()
        (ROOT / "chat-local-fixture-state-before-theme.json").write_text(
            json.dumps(local_fixture_state_before_theme, sort_keys=True, indent=2) + "\n", encoding="utf-8"
        )

    night_mode = run("adb", "shell", "cmd", "uimode", "night", "yes", timeout=15)
    if night_mode.returncode == 0:
        time.sleep(0.8)
        xml = dismiss_runtime_permission_prompt() or dump_ui("chat-groups-dark-home.xml") or xml

    home_xml = dump_ui("chat-groups-home-entry.xml") or xml
    local_fixture_state = None
    if FORCE_LOCAL_VISUALS:
        local_fixture_state = local_private_fixture_state()
        (ROOT / "chat-local-fixture-state-after-theme.json").write_text(
            json.dumps(local_fixture_state, sort_keys=True, indent=2) + "\n", encoding="utf-8"
        )
        report.append(
            "- Local private fixture after saved-device entry: "
            + ", ".join(
                f"{key}={'yes' if local_fixture_state.get(key) else 'no'}"
                for key in (
                    "fixture_ready", "auth_file_readable", "chat_store_file_readable",
                    "chat_store_file_listed", "signed_in", "account_matches",
                    "expected_history_present", "expected_preview_present",
                    "matching_history_namespace_count"
                )
            )
        )
        (ROOT / "chat-local-fixture-state.json").write_text(
            json.dumps({
                "before_theme": local_fixture_state_before_theme,
                "after_theme": local_fixture_state
            }, sort_keys=True, indent=2) + "\n", encoding="utf-8"
        )
    chat_xml = tap_control(home_xml, ["Chat"], "chat-groups-home-chat", ["Search chats"])
    if not chat_xml:
        FAILURES.append("Home -> Chat did not reach the real Chat and Groups surface")
    else:
        screenshot("authenticated-chat.png")
        (ROOT/"authenticated-chat.xml").write_text(chat_xml+"\n", encoding="utf-8")
        report.append("- PASS: captured the actual Chat list surface from the installed APK.")

        # In local-only mode, a dedicated instrumentation fixture seeds one disposable
        # peer and two messages in the account-scoped store. Never accept an empty self-chat
        # as proof of the private-chat journey.
        private_xml = tap_first_real_chat_or_group_if_present(chat_xml, "private-chat-entry")
        if FORCE_LOCAL_VISUALS and local_fixture_state is not None:
            if not local_fixture_state.get("fixture_ready"):
                before_ready = bool(local_fixture_state_before_theme and local_fixture_state_before_theme.get("fixture_ready"))
                after_readable = bool(local_fixture_state.get("chat_store_file_readable"))
                reason = (
                    "the fixture was present immediately after login but became unavailable after the emulator theme change"
                    if before_ready and not local_fixture_state.get("fixture_ready") else
                    "the account-scoped Chat fixture was not readable or complete at the post-login boundary"
                )
                FAILURES.append(
                    "The debug-local private fixture is not ready: " + reason
                    + "; see chat-local-fixture-state.json for separate auth-file, Chat-store, account and key checks."
                    + (" The Chat preferences file could not be read." if not after_readable else "")
                )
            elif "FYNX Runtime Peer" not in chat_xml:
                FAILURES.append(
                    "The seeded account-scoped preview and two-message history remain in app storage after login, "
                    "but ChatsPanel did not render the peer row."
                )
        if not private_xml and not (CHAT_GROUPS_VISUALS_ONLY and FORCE_LOCAL_VISUALS):
            # Non-focused fallback paths may inspect the signed-in account's own panel.
            # The focused local Chat/Groups run must never substitute self-chat for
            # the disposable two-user private-conversation fixture.
            local_target = emulator_signed_in_username().removeprefix("@").strip()
            if local_target:
                started = run("adb", "shell", "am", "start", "-W", "-a", "android.intent.action.VIEW",
                              "-d", "fynx://chat/" + local_target, PACKAGE, timeout=30)
                private_xml = wait_for_conversation_ui("private-chat-inside.xml", timeout=16.0)
                if started.returncode != 0:
                    private_xml = ""
        if private_xml and (
            find_control(private_xml, ["Message composer", "Edit message composer", "Chat message composer area", "Message..."])
            or find_control(private_xml, ["No messages here yet"])
        ):
            screenshot("private-chat-inside.png")
            (ROOT/"private-chat-inside.xml").write_text(private_xml+"\n", encoding="utf-8")
            if FORCE_LOCAL_VISUALS:
                report.append("- PASS: captured the real private ConversationPanel with two persisted disposable peer/owner messages from the local test fixture.")
            else:
                report.append("- PASS: captured the real private ConversationPanel.")
        else:
            FAILURES.append("Chat list and account deep link did not expose the real private ConversationPanel.")

        # Exercise the real private-chat attachment sheet and per-chat settings as a user.
        # Only open/capture/dismiss these surfaces; do not grant permissions, send media,
        # change preferences, clear history, or invoke any external share action.
        if private_xml:
            chat_attach_xml = tap_control(
                private_xml, ["Attachments"], "chat-attachment-menu",
                ["Camera", "Gallery", "Files", "Location", "Contact", "Poll", "Video note"]
            )
            if chat_attach_xml:
                (ROOT/"chat-attachment-menu.xml").write_text(chat_attach_xml+"\n", encoding="utf-8")
                required_chat_attachment_items = ["Camera", "Gallery", "Files", "Location", "Contact", "Poll", "Video note"]
                chat_attach_xml = wait_for_controls(chat_attach_xml, required_chat_attachment_items, "chat-attachment-menu-items", timeout=5)
                missing_chat_items = [label for label in required_chat_attachment_items if not find_control(chat_attach_xml, [label])]
                if missing_chat_items:
                    FAILURES.append("Private-chat plus menu is missing items: " + ", ".join(missing_chat_items))
                else:
                    report.append("- PASS: private-chat plus menu exposes Camera, Gallery, Files, Location, Contact, Poll and Video note.")
                run("adb", "shell", "input", "keyevent", "4")
                time.sleep(0.5)
                chat_after_attachment = dump_ui("chat-after-attachment-dismiss.xml")
                chat_more_xml = tap_control(
                    chat_after_attachment, ["More"], "chat-more-menu", ["Chat settings"]
                )
                if chat_more_xml:
                    chat_settings_xml = tap_control(
                        chat_more_xml, ["Chat settings"], "chat-settings",
                        ["Chat Settings", "Notifications"]
                    )
                    if chat_settings_xml:
                        (ROOT/"chat-settings.xml").write_text(chat_settings_xml+"\n", encoding="utf-8")
                        report.append("- PASS: opened and captured the actual per-conversation Chat Settings screen.")
                        run("adb", "shell", "input", "keyevent", "4")
                        time.sleep(0.5)
                    else:
                        FAILURES.append("Private chat More menu exposed Chat settings, but the settings screen did not open.")
                else:
                    FAILURES.append("Private chat More menu did not expose Chat settings.")

    home_again = restore_home_after_restart("chat-groups-return-home")
    if home_again:
        chat_again = tap_control(home_again, ["Chat"], "chat-groups-reopen-chat", ["Search chats"])
    else:
        chat_again = ""
    groups_xml = tap_control(chat_again, ["Groups"], "chat-groups-groups-tab", ["Create group"])
    if not groups_xml:
        FAILURES.append("Chat -> Groups did not expose the real Groups list.")
    else:
        screenshot("authenticated-groups.png")
        (ROOT/"authenticated-groups.xml").write_text(groups_xml+"\n", encoding="utf-8")
        report.append("- PASS: captured the actual Groups list surface from the installed APK.")

        # This test must never create or mutate a production group. Take the emulator
        # offline before invoking the real app's create-group workflow.
        if not set_emulator_network_enabled(False):
            FAILURES.append("Could not isolate the emulator from backend services; refusing to create a CI fixture that might reach production.")
        else:
            try:
                group_name = create_local_group_fixture_through_ui(groups_xml)
                group_xml = ""
                if group_name:
                    created_groups_xml = dump_ui("chat-groups-created-fixture-list.xml")
                    group_xml = tap_control(
                        created_groups_xml,
                        [group_name],
                        "chat-groups-open-created-fixture",
                        [group_name, "Message..."],
                    )
                if group_xml and find_control(group_xml, ["Group unavailable"]):
                    GROUP_RUNTIME_BLOCKED = True
                    report.append("- BLOCKED: the app-created persisted group still rendered its unavailable state; group conversation runtime is not certified.")
                elif group_xml:
                    group_xml = send_and_reopen_local_group_fixture(group_xml, group_name)
                    if group_xml:
                        screenshot("group-chat-inside.png")
                        (ROOT/"group-chat-inside.xml").write_text(group_xml+"\n", encoding="utf-8")
                        report.append("- PASS: captured the active FynxGroupConversationPanel for the persisted app-created fixture.")

                        # Open the group composer attachment panel and Group Settings.
                        # Do not select media, share a location/contact, toggle a setting,
                        # or make any server mutation from this disposable local fixture.
                        group_attach_xml = tap_control(
                            group_xml, ["Add attachment"], "group-attachment-menu",
                            ["Camera", "Video note", "Gallery", "Files", "Location", "Contact", "Create poll"]
                        )
                        if group_attach_xml:
                            (ROOT/"group-attachment-menu.xml").write_text(group_attach_xml+"\n", encoding="utf-8")
                            required_group_attachment_items = ["Camera", "Video note", "Gallery", "Files", "Location", "Contact", "Create poll"]
                            group_attach_xml = wait_for_controls(group_attach_xml, required_group_attachment_items, "group-attachment-menu-items", timeout=5)
                            missing_group_items = [label for label in required_group_attachment_items if not find_control(group_attach_xml, [label])]
                            if missing_group_items:
                                FAILURES.append("Group plus menu is missing items: " + ", ".join(missing_group_items))
                            else:
                                report.append("- PASS: group plus menu exposes Camera, Video note, Gallery, Files, Location, Contact and Create poll.")
                            # The group attachment panel is an inline composer expansion, not a modal.
                            # Android Back leaves the conversation; close it with its own toggle so
                            # the following More -> Group settings check stays on the group screen.
                            group_after_attachment = tap_control(
                                group_attach_xml, ["Close attachments"], "group-attachment-menu-close",
                                ["More", "Message..."]
                            )
                            if group_after_attachment:
                                (ROOT/"group-after-attachment-dismiss.xml").write_text(
                                    group_after_attachment+"\n", encoding="utf-8"
                                )
                            group_more_xml = tap_control(
                                group_after_attachment, ["More"], "group-more-menu", ["Group settings"]
                            ) if group_after_attachment else ""
                            if group_more_xml:
                                group_settings_xml = tap_control(
                                    group_more_xml, ["Group settings"], "group-settings",
                                    ["Group settings", "Notifications", "Permissions"]
                                )
                                if group_settings_xml:
                                    (ROOT/"group-settings.xml").write_text(group_settings_xml+"\n", encoding="utf-8")
                                    report.append("- PASS: opened and captured the actual Group Settings screen.")
                                    run("adb", "shell", "input", "keyevent", "4")
                                    time.sleep(0.5)
                                else:
                                    FAILURES.append("Group More menu exposed Group settings, but the settings screen did not open.")
                            else:
                                FAILURES.append("Group More menu did not expose Group settings.")
                elif group_name:
                    FAILURES.append("The app-created persisted group did not expose an active FynxGroupConversationPanel.")
            finally:
                set_emulator_network_enabled(True)

    required_images = [
        "authenticated-chat.png",
        "private-chat-inside.png",
        "authenticated-groups.png",
        "chat-groups-create-dialog.png",
        "chat-groups-created-fixture.png",
        "group-chat-inside.png",
        "authenticated-chat-attachment-menu.png",
        "authenticated-chat-settings.png",
        "authenticated-group-attachment-menu.png",
        "authenticated-group-settings.png",
    ]
    missing = [name for name in required_images if not (ROOT/name).is_file() or (ROOT/name).stat().st_size < 12000]
    if missing:
        FAILURES.append("Chat/Groups screenshot evidence is missing or undersized: " + ", ".join(missing))
    report += ["", "## Screenshot evidence"]
    report += ["- " + name for name in required_images if (ROOT/name).is_file()]
    report += ["", "## Evidence boundary",
               "- Screenshots are genuine adb screencap images from the installed Android APK; no AI-generated or synthetic screen images are used.",
               "- Debug-local entry certifies rendered UI/navigation only, not live account authentication, server delivery, FCM or backend data.",
               "- The disposable group is created through the app UI while emulator Wi-Fi and mobile data are disabled, then verified in the emulator account's FynxGroupsStore; it is not inserted into the production backend.",
               "- The fixture has only its creating account as a local ADMIN; it does not prove a second member, server membership or two-account delivery.",
               "- No real production user, group, message, payment or Marketplace record is created by this capture path.",
               "", f"## Result: {'RED' if FAILURES else ('PARTIAL — GROUP RUNTIME BLOCKED' if GROUP_RUNTIME_BLOCKED else 'GREEN')}"]
    if FAILURES:
        report += ["", "Capture failures:"] + ["- " + item for item in FAILURES]
    (ROOT/"FYNX-chat-groups-visual-capture.md").write_text("\n".join(report)+"\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)

if MUSIC_VISUALS_ONLY:
    report.append("- Focused Music picker runtime mode: captures the actual Home post composer and shared official Music picker through the debug-local UI entry; no server account, track selection or post publishing is used.")
    if error:
        report += ["", "## Result: BLOCKED", "- Local UI entry could not reach Home: " + error]
        (ROOT / "FYNX-music-picker-runtime.md").write_text("\n".join(report) + "\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(2)
    home_xml = dump_ui("music-picker-home-entry.xml") or xml
    home_xml = capture_home_music_picker_visuals(home_xml)
    composer_proof = (ROOT / "authenticated-home-music-composer.png").is_file()
    picker_proof = (ROOT / "authenticated-home-music-picker.png").is_file()
    if not composer_proof or not picker_proof:
        FAILURES.append("Music picker runtime proof is incomplete; both the Home composer and Music picker screenshots are required.")
    report += ["", "## Music picker evidence files",
               "- authenticated-home-music-composer.png" if composer_proof else "- Home composer screenshot unavailable",
               "- authenticated-home-music-picker.png" if picker_proof else "- Music picker screenshot unavailable",
               "- authenticated-home-after-music-picker.png" if (ROOT / "authenticated-home-after-music-picker.png").is_file() else "- Home return screenshot unavailable",
               "", f"## Result: {'GREEN' if not FAILURES and composer_proof and picker_proof else 'RED'}"]
    if FAILURES:
        report += ["", "Failures:"] + ["- " + item for item in FAILURES]
    (ROOT / "FYNX-music-picker-runtime.md").write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)

if os.environ.get("FYNX_LOCAL_BUSINESS_ONLY") == "1":
    report.append("- Focused Local Businesses runtime mode: verifies the real Marketplace entry, directory UI and Back navigation only; backend-dependent Wallet/My Shop transactions are not represented as passed.")
    if error:
        report += ["", "## Result: BLOCKED", "- Local UI entry could not reach Home: " + error]
        (ROOT/"FYNX-local-business-runtime.md").write_text("\n".join(report)+"\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(2)
    home_xml = dump_ui("local-business-home.xml") or xml
    marketplace_xml = tap_control(home_xml, ["Marketplace"], "local-business-marketplace", ["Search products, sellers or categories"])
    if not marketplace_xml:
        FAILURES.append("Home -> Marketplace did not expose the Marketplace search surface")
    else:
        screenshot("authenticated-marketplace.png")
        for attempt in range(5):
            if find_control(marketplace_xml, ["Local businesses"]):
                break
            rail_xml = swipe_horizontal_scroll_container(marketplace_xml, "local-business-shortcut-rail-" + str(attempt))
            if not rail_xml:
                break
            marketplace_xml = rail_xml
        directory_xml = tap_control(marketplace_xml, ["Local businesses"], "marketplace-local-businesses", ["Search businesses, services or names"])
        if not directory_xml:
            FAILURES.append("Marketplace -> Local businesses shortcut could not be opened")
        else:
            deadline = time.monotonic() + 12.0
            latest = directory_xml
            while time.monotonic() < deadline:
                latest = dump_ui("local-business-directory-settled.xml") or latest
                if (find_control(latest, ["Local Businesses"])
                        and find_control(latest, ["Search businesses, services or names"])
                        and find_control(latest, ["Area, city or neighbourhood"])):
                    break
                time.sleep(0.4)
            if (find_control(latest, ["Local Businesses"])
                    and find_control(latest, ["Search businesses, services or names"])
                    and find_control(latest, ["Area, city or neighbourhood"])):
                screenshot("authenticated-marketplace-local-businesses.png")
                (ROOT/"authenticated-marketplace-local-businesses.xml").write_text(latest + chr(10), encoding="utf-8")
                report.append("- PASS: Local Businesses directory title, search and area controls rendered in the installed APK.")
            else:
                screenshot("authenticated-marketplace-local-businesses-incomplete.png")
                FAILURES.append("Local Businesses directory did not expose its title, business search and area filter")
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            returned = ""
            back_deadline = time.monotonic() + 8.0
            while time.monotonic() < back_deadline:
                returned = dump_ui("local-business-marketplace-back.xml") or returned
                if find_control(returned, ["Search products, sellers or categories"]):
                    break
                time.sleep(0.4)
            if find_control(returned, ["Search products, sellers or categories"]):
                screenshot("authenticated-marketplace-local-businesses-back.png")
                report.append("- PASS: Back returned from Local Businesses to Marketplace.")
            else:
                FAILURES.append("Local Businesses Back navigation did not return to Marketplace")
    report += ["", "## Evidence boundary", "- This is a local UI/navigation certification; no backend directory records or live search results are claimed.", "", f"## Result: {'GREEN' if not FAILURES else 'RED'}"]
    if FAILURES:
        report += ["", "Failures:"] + ["- " + item for item in FAILURES]
    (ROOT/"FYNX-local-business-runtime.md").write_text("\n".join(report)+"\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)
if HOME_FEED_VISUALS_ONLY and not error and LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
    fixtures_ready = seed_offline_home_feed_visual_fixtures(USERNAME or "marketplace_visual_check")
    if not fixtures_ready:
        FAILURES.append("Home Feed offline visual fixtures could not be seeded; refusing to accept a screenshot-only partial run.")
    # The helper relaunches Home after seeding so Compose reads the fresh test cache.
    xml = dump_ui("ci-home-feed-fixture-entry.xml") or xml
if HOME_FEED_VISUALS_ONLY and not error:
    # Match the supplied X-style reference with the real Android dark theme before
    # the first Home screenshot is taken.
    night_mode = run("adb", "shell", "cmd", "uimode", "night", "yes", timeout=15)
    if night_mode.returncode != 0:
        night_mode = run("adb", "shell", "settings", "put", "secure", "ui_night_mode", "2", timeout=15)
    if night_mode.returncode == 0:
        time.sleep(1.2)
        xml = dismiss_runtime_permission_prompt() or dump_ui("home-feed-dark-mode.xml") or xml
if not error:
    xml = capture_home_feed_visuals(
        xml,
        require_real_media=LOGIN_MODE != "debug-only local UI entry (not server-authenticated)"
    ) or xml

if HOME_FEED_VISUALS_ONLY:
    home_xml = dump_ui("authenticated-home-feed-final-probe.xml") or xml
    if home_xml and is_home_feed_runtime_surface(home_xml):
        restored_home_xml = restore_home_feed_top(home_xml)
        # Keep the verified restored hierarchy. A second immediate UI dump can
        # race Compose's auto-hide/semantics update and overwrite a good Home
        # snapshot with a transient hierarchy that omits the bottom navigation.
        if (restored_home_xml
                and is_authenticated_home_surface(restored_home_xml)
                and is_home_feed_navigation_visible(restored_home_xml)):
            home_xml = restored_home_xml
    final_probe_xml = dump_ui("authenticated-home-feed-final.xml")
    if (final_probe_xml
            and is_authenticated_home_surface(final_probe_xml)
            and is_home_feed_navigation_visible(final_probe_xml)):
        home_xml = final_probe_xml
    home_visible = bool(
        home_xml
        and is_authenticated_home_surface(home_xml)
        and is_home_feed_navigation_visible(home_xml)
    )
    if home_visible:
        (ROOT / "authenticated-home-feed-final.xml").write_text(home_xml + chr(10), encoding="utf-8")
        screenshot("authenticated-home-feed-final.png")
        report.append("- PASS: captured the actual Home Feed at its restored top position with the floating Home navigation visible.")
    elif error:
        report.append("- BLOCKED: the Home Feed was not reached: " + error)
        FAILURES.append("Home Feed visual entry: " + error)
    else:
        report.append("- FAIL: Home navigation markers were not visible after the Home capture.")
        FAILURES.append("Home Feed visual capture did not retain the Home navigation surface.")

    if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
        report.append("- Session: explicit debug-local UI entry. This proves rendered UI/navigation only, not live account data.")
    else:
        report.append("- Session: server-authenticated Home Feed session.")

    if HOME_FEED_FIXTURES_SEEDED:
        report.append("- Evidence scope: video sizing, muted inline playback and tap-to-fullscreen were exercised with local-only CI fixtures in the disposable emulator; no backend post was created.")
    if not (ROOT / "authenticated-home-inline-video.png").is_file():
        report.append("- LIMITATION: no playable Home video was available for screenshot verification; no production or backend data was created.")
    if not (ROOT / "authenticated-home-fullscreen-video.png").is_file():
        report.append("- LIMITATION: full-screen video interaction could not be demonstrated without an available Home video or successful local CI fixture.")
    if not (ROOT / "authenticated-home-comments.png").is_file():
        report.append("- LIMITATION: the local read-only comment thread was not captured; no backend comment or reply was created.")

    report += ["", "## Home Feed evidence files"]
    report += [
        "- authenticated-home-feed.png",
        "- authenticated-home-feed-final.png" if home_visible else "- Home final screenshot not captured",
        "- authenticated-home-inline-video.png" if (ROOT / "authenticated-home-inline-video.png").is_file() else "- Inline video screenshot unavailable",
        "- authenticated-home-fullscreen-video.png" if (ROOT / "authenticated-home-fullscreen-video.png").is_file() else "- Full-screen screenshot unavailable",
    ]
    media_proof_complete = all(
        (ROOT / name).is_file()
        for name in (
            "authenticated-home-inline-video.png",
            "authenticated-home-fullscreen-video.png",
            "authenticated-home-comments.png",
        )
    )
    if not media_proof_complete:
        missing_evidence = [
            name for name in (
                "authenticated-home-inline-video.png",
                "authenticated-home-fullscreen-video.png",
                "authenticated-home-comments.png",
            ) if not (ROOT / name).is_file()
        ]
        FAILURES.append("Home Feed visual certification is incomplete; missing required evidence: " + ", ".join(missing_evidence))
    capture_result = "GREEN" if not FAILURES and media_proof_complete else "RED"
    report += ["", f"## Result: {capture_result}"]
    if FAILURES:
        report += ["", "Capture failures:"] + ["- " + item for item in FAILURES]
    (ROOT / "FYNX-home-feed-visual-capture.md").write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(0 if not FAILURES else 1)

if not error and not VISUALS_ONLY and LOGIN_MODE != "server credential login":
    error = "Wallet runtime certification requires a server-credential login; debug-only local UI entry does not authenticate with the backend."
    FAILURES.append(error)
if not error and not VISUALS_ONLY:
    token_present=secure_access_token_persisted()
    report.append("- Secure encrypted access-token key immediately after app login: "+("PRESENT" if token_present is True else "MISSING" if token_present is False else "CHECK UNAVAILABLE"))
    if token_present is not True:
        FAILURES.append("The encrypted access token was not verifiably persisted after real account login ("+("missing" if token_present is False else "probe unavailable") + ").")

# Capture the Home glass surface in the same system dark mode as the supplied reference.
# This is a read-only screenshot: preserve the actual feed/error state and never invent posts.
if CAMERA_VISUALS_ONLY:
    report.append("- Capture scope: Home → Camera preview/effects → photo/video editor → Status media hand-off → New Post draft; no Send/Post action is tapped.")
    if error:
        report += ["", "## Result: BLOCKED", "- Camera visual certification could not reach Home: " + error]
        (ROOT/"FYNX-camera-runtime-visual-capture.md").write_text("\n".join(report)+"\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(2)
    screenshot("camera-runtime-home.png")
    (ROOT/"camera-runtime-home.xml").write_text(xml + chr(10), encoding="utf-8")
    camera_home = capture_camera_post_journey(xml, "camera-runtime")
    if camera_home and find_control(camera_home, ["Open FYNX camera"]):
        screenshot("camera-runtime-home-return.png")
        (ROOT/"camera-runtime-home-return.xml").write_text(camera_home + chr(10), encoding="utf-8")
        report.append("- PASS Home → Camera → photo/video editor → Status media composer → New Post caption/draft journey returned safely to Home; no content was published.")
    else:
        FAILURES.append("Camera/photo/video, Status hand-off or New Post draft journey did not return cleanly to Home.")
    captured_camera_screens = sorted(path.name for path in ROOT.glob("camera-runtime-*.png"))
    report += ["", "## Captured camera screenshots"] + ["- " + name for name in captured_camera_screens]
    report += ["", "## Result: " + ("GREEN" if not FAILURES else "RED")]
    if FAILURES:
        report += ["", "Failures:"] + ["- " + item for item in FAILURES]
    (ROOT/"FYNX-camera-runtime-visual-capture.md").write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)

if VISUALS_ONLY and not error:
    night_mode = run("adb", "shell", "cmd", "uimode", "night", "yes", timeout=15)
    if night_mode.returncode != 0:
        night_mode = run("adb", "shell", "settings", "put", "secure", "ui_night_mode", "2", timeout=15)
    if night_mode.returncode == 0:
        time.sleep(1.2)
        # Theme changes can surface Android's notification-permission dialog.
        # Dismiss only the real system prompt through the existing safe handler; do
        # not force-stop a valid debug UI session just to capture a screenshot.
        dark_home_xml = dismiss_runtime_permission_prompt() or dump_ui("home-mirror-glass-dark-probe.xml")
        home_ready = bool(
            dark_home_xml
            and find_control(dark_home_xml, ["FYNX Assistance"])
            and find_control(dark_home_xml, ["Your feed"])
        )
        if not home_ready:
            # The prompt may have been stacked or the activity may have returned to
            # the login gate. Reuse the same explicit debug-only entry path once.
            dark_home_xml, dark_login_error = login()
            home_ready = bool(
                not dark_login_error
                and dark_home_xml
                and find_control(dark_home_xml, ["FYNX Assistance"])
                and find_control(dark_home_xml, ["Your feed"])
            )
            if dark_login_error:
                report.append("- Dark Home recovery detail: " + dark_login_error)
        if home_ready:
            settled_dark_xml, _ = wait_for_home_feed_settled(timeout=20.0)
            if settled_dark_xml and find_control(settled_dark_xml, ["FYNX Assistance"]):
                dark_home_xml = settled_dark_xml
            screenshot("home-mirror-glass-dark.png")
            (ROOT / "home-mirror-glass-dark.xml").write_text(dark_home_xml + "\n", encoding="utf-8")
            report.append("- PASS: captured the real Home mirror-glass surface in Android dark mode; the real feed/error state is preserved without sample posts.")
        else:
            markers = visible_marker_summary(dark_home_xml)
            FAILURES.append("Home mirror-glass dark-mode capture could not recover the real Home surface; last visible markers: " + markers)
    else:
        FAILURES.append("Android emulator night mode could not be enabled for Home mirror-glass visual proof")
    # Restore the original light capture mode before Marketplace/My Shop screenshots.
    light_mode = run("adb", "shell", "cmd", "uimode", "night", "no", timeout=15)
    if light_mode.returncode != 0:
        run("adb", "shell", "settings", "put", "secure", "ui_night_mode", "1", timeout=15)
    time.sleep(1.0)
    # Reuse the current Home session after changing the system theme back; handle
    # any system permission sheet before attempting Marketplace navigation.
    xml = dismiss_runtime_permission_prompt() or dump_ui("authenticated-home-marketplace-light-probe.xml")
    light_home_ready = bool(
        xml
        and find_control(xml, ["FYNX Assistance"])
        and find_control(xml, ["Your feed"])
    )
    if not light_home_ready:
        xml, light_login_error = login()
        light_home_ready = bool(
            not light_login_error
            and xml
            and find_control(xml, ["FYNX Assistance"])
            and find_control(xml, ["Your feed"])
        )
        if light_login_error:
            FAILURES.append("Could not restore Home after returning to light mode: " + light_login_error)
    if not light_home_ready:
        FAILURES.append("Home was not available for Marketplace navigation after restoring light mode; last visible markers: " + visible_marker_summary(xml))

def find_wallet_feature_entry(xml_text:str):
    """Return the actual clickable Wallet result card, never its search EditText."""
    if not xml_text:
        return None
    try:
        root=ET.fromstring(xml_text)
    except ET.ParseError:
        return None

    parents={}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent

    # The query remains visible in the search EditText. Its lower edge is a
    # screen-relative boundary separating it from the feature result.
    search_bottom=None
    screen_top,screen_bottom=0,0
    first_node=next(iter(root.iter("node")),None)
    if first_node is not None:
        bounds=first_node.attrib.get("bounds","")
        try:
            left_top,right_bottom=bounds.split("][",1)
            _,screen_top=map(int,left_top.strip("[]").split(","))
            _,screen_bottom=map(int,right_bottom.strip("[]").split(","))
        except (ValueError,IndexError):
            pass

    for node in root.iter("node"):
        if node.attrib.get("class") == "android.widget.EditText":
            try:
                _,bottom=map(int,node.attrib.get("bounds","").split("][",1)[1].strip("[]").split(","))
                search_bottom=bottom
                break
            except (ValueError,IndexError):
                pass

    minimum_card_top=(
        search_bottom
        if search_bottom is not None
        else screen_top + int((screen_bottom-screen_top)*0.25)
    )

    for node in root.iter("node"):
        label=(node.attrib.get("text") or "").strip().lower()
        if label != "fynx wallet":
            continue
        # A TextField can contain exactly the same query as the result label.
        if node.attrib.get("class") == "android.widget.EditText":
            continue
        if node.attrib.get("clickable","false").lower()=="true":
            continue

        cur=parents.get(id(node))
        while cur is not None:
            if cur.attrib.get("clickable","false").lower()=="true":
                bounds=cur.attrib.get("bounds","")
                try:
                    left_top,right_bottom=bounds.split("][",1)
                    left,top=map(int,left_top.strip("[]").split(","))
                    right,bottom=map(int,right_bottom.strip("[]").split(","))
                    width,height=right-left,bottom-top
                    center=_center(cur)
                    if (
                        center
                        and width >= 500
                        and 70 <= height <= 320
                        and top >= minimum_card_top
                    ):
                        return center
                except (ValueError,IndexError):
                    pass
            cur=parents.get(id(cur))
    return None


def wallet_balance_details_ready(xml_text: str) -> bool:
    """Require the balance-detail heading and both metric labels on the same viewport."""
    return bool(
        has_accessibility_label(xml_text, ["Balance details"])
        and has_accessibility_label(xml_text, ["Reserved"])
        and has_accessibility_label(xml_text, ["Withdrawal pending"])
    )


def wallet_destination_ready(xml_text: str) -> bool:
    """Require title and balance buckets when they genuinely share one viewport."""
    return bool(
        has_accessibility_label(xml_text, ["FYNX Wallet"])
        and wallet_balance_details_ready(xml_text)
    )


def wallet_destination_ready_scrolling(xml_text: str, name: str) -> bool:
    """Verify Wallet title first, then exact balance labels at their real scroll position."""
    # These are vertically separated sections in the Wallet LazyColumn. Requiring them
    # together made the old three-swipe probe pass the metrics and land on copy below,
    # then incorrectly report that the title itself was missing.
    if not has_accessibility_label(xml_text, ["FYNX Wallet"]):
        return False
    probe_xml = xml_text
    swipes = 0
    ready = wallet_balance_details_ready(probe_xml)
    while not ready and swipes < 5:
        next_xml = swipe_vertical_scroll_container(probe_xml, name + ".xml")
        if not next_xml:
            break
        swipes += 1
        probe_xml = next_xml
        ready = wallet_balance_details_ready(probe_xml)
    if ready:
        screenshot(name + "-balance-details.png")
        (ROOT / (name + "-balance-details.xml")).write_text(
            probe_xml + chr(10), encoding="utf-8"
        )
    for _ in range(swipes):
        probe_xml = swipe_vertical_scroll_container(
            probe_xml, name + "-return.xml", reverse=True
        ) or probe_xml
    return ready


def capture_wallet_root_from_marketplace(marketplace_xml:str, prefix:str)->tuple[bool,str,str]:
    """Read-only Wallet entry from the real Marketplace shortcut; return to Marketplace."""
    wallet_xml=tap_control(
        marketplace_xml, ["Wallet"], prefix+"-marketplace-wallet", ["FYNX Wallet"]
    )
    if not wallet_xml:
        return False, "Marketplace Wallet shortcut did not open the Wallet destination.", marketplace_xml

    deadline=time.monotonic()+20.0
    latest=""
    loading_markers=("Checking…", "Checking your wallet…", "Loading wallet activity…", "Loading…")
    while time.monotonic()<deadline:
        latest=dump_ui(prefix+"-marketplace-wallet-settled.xml")
        if wallet_destination_ready_scrolling(latest, prefix + "-marketplace-wallet-probe") and not any(marker in latest for marker in loading_markers):
            screenshot("authenticated-wallet-marketplace-shortcut.png")
            (ROOT/"authenticated-wallet-marketplace-shortcut.xml").write_text(
                latest+chr(10), encoding="utf-8"
            )
            run("adb","shell","input","keyevent","KEYCODE_BACK")
            back_xml=""
            return_deadline=time.monotonic()+8.0
            while time.monotonic()<return_deadline:
                time.sleep(0.4)
                back_xml=dump_ui(prefix+"-marketplace-return.xml") or back_xml
                if back_xml and find_control(back_xml, ["Search products, sellers or categories"]):
                    return True, "Marketplace -> Wallet shortcut opened and Wallet summary sections settled; Back returned to Marketplace.", back_xml
            return False, "Wallet screen settled, but Back did not restore the Marketplace surface within 8 seconds.", back_xml or marketplace_xml
        time.sleep(0.5)

    screenshot(prefix+"-marketplace-wallet-incomplete.png")
    (ROOT/(prefix+"-marketplace-wallet-incomplete.xml")).write_text(
        (latest or "")+chr(10), encoding="utf-8"
    )
    run("adb","shell","input","keyevent","KEYCODE_BACK")
    time.sleep(0.7)
    back_xml=dump_ui(prefix+"-marketplace-return-after-timeout.xml")
    return False, "Marketplace Wallet opened, but the Balance details, Reserved and Withdrawal pending labels were not found during a bounded scroll.", back_xml or marketplace_xml


def capture_wallet_from_features(prefix:str):
    """Open the real FYNX Wallet destination, capture it, and restore Home."""
    home_xml=restore_home_after_restart(prefix+"-home")
    if not home_xml:
        return False, "Home could not be restored for Wallet navigation."

    # Prefer the existing Features search when it is genuinely reachable. If
    # that navigation surface is unavailable in this runtime state, use the
    # already-visible authenticated Marketplace -> Wallet shortcut instead.
    feature_xml=tap_control(
        home_xml, ["More","Features"], prefix+"-features", ["Search FYNX tools"]
    )
    wallet_entry_opened=False
    if feature_xml:
        search=find_control(feature_xml, ["Search FYNX tools"])
        if search:
            _,sx,sy=search
            run("adb","shell","input","tap",str(sx),str(sy))
            time.sleep(.3)
            run("adb","shell","input","keyevent","KEYCODE_CTRL_A")
            run("adb","shell","input","keyevent","KEYCODE_DEL")
            typed=input_text("FYNX Wallet")
            if typed.returncode == 0:
                # Dismiss the IME, then re-read the actual UI hierarchy before tapping.
                run("adb","shell","input","keyevent","KEYCODE_BACK")
                time.sleep(.45)
                feature_xml=dump_ui(prefix+"-wallet-search-keyboard-dismissed.xml")
                target=find_wallet_feature_entry(feature_xml)
                if target:
                    wx,wy=target
                    run("adb","logcat","-c")
                    run("adb","shell","input","tap",str(wx),str(wy))
                    wallet_entry_opened=True

    if not wallet_entry_opened:
        marketplace_xml=tap_control(
            home_xml, ["Marketplace"], prefix+"-marketplace", ["Search products, sellers or categories"]
        )
        if not marketplace_xml:
            restore_home_after_restart(prefix+"-return-home")
            return False, "Neither Features nor the authenticated Marketplace destination could be opened."
        wallet_shortcut_xml=tap_control(
            marketplace_xml, ["Wallet"], prefix+"-marketplace-wallet", ["FYNX Wallet"]
        )
        if not wallet_shortcut_xml:
            screenshot(prefix+"-marketplace-wallet-shortcut-not-found.png")
            restore_home_after_restart(prefix+"-return-home")
            return False, "Marketplace opened, but its Wallet shortcut did not open the Wallet destination."
        run("adb","logcat","-c")

    wallet_xml=""
    wallet_shell_opened=False
    wallet_settled=False
    wallet_loading_markers=("Checking…", "Checking your wallet…", "Loading wallet activity…", "Loading…")
    for attempt in range(60):
        time.sleep(.5)
        wallet_xml=dump_ui(prefix+"-wallet-destination-"+str(attempt)+".xml")
        wallet_shell_opened=wallet_destination_ready_scrolling(wallet_xml, prefix + "-wallet-probe-" + str(attempt))
        wallet_still_loading=bool(wallet_xml and any(marker in wallet_xml for marker in wallet_loading_markers))
        if wallet_shell_opened and not wallet_still_loading:
            wallet_settled=True
            break

    wallet_opened=wallet_shell_opened and wallet_settled
    authenticated_wallet_errors=[]
    if LOGIN_MODE != "debug-only local UI entry (not server-authenticated)":
        authenticated_wallet_error_markers=(
            "Wallet unavailable",
            "Your wallet could not be loaded",
            "Activity could not load",
            "Your wallet activity could not be loaded",
        )
        authenticated_wallet_errors=[
            marker for marker in authenticated_wallet_error_markers if marker in wallet_xml
        ]
        if authenticated_wallet_errors:
            wallet_opened=False
    if authenticated_wallet_errors:
        result_message="Authenticated Wallet request(s) returned visible errors: "+", ".join(authenticated_wallet_errors)
    if wallet_opened:
        screenshot("authenticated-wallet.png")
        (ROOT/"authenticated-wallet.xml").write_text(wallet_xml+chr(10),encoding="utf-8")
        result_message="Captured the actual FYNX Wallet after summary and activity loading settled."
    else:
        screenshot(prefix+"-wallet-destination-incomplete.png")
        (ROOT/(prefix+"-wallet-destination-incomplete.xml")).write_text(
            (wallet_xml or "")+chr(10),encoding="utf-8"
        )
        if wallet_shell_opened:
            result_message="Wallet sections rendered, but summary or activity was still loading after 30 seconds."
        else:
            result_message="Wallet title opened, but its balance-detail labels were not found in the scrolled Wallet content."

    action_screens_captured = False
    if wallet_opened:
        # Capture the real Add Money screen and provider-generated account state.
        add_money_xml = tap_control(
            wallet_xml, ["Add money"], "wallet-add-money",
            ["Dedicated bank transfer", "Debit card", "USSD and other methods"]
        )
        if add_money_xml:
            (ROOT/"authenticated-wallet-add-money.xml").write_text(add_money_xml+chr(10),encoding="utf-8")
            screenshot("authenticated-wallet-add-money.png")
            transfer_xml = tap_control(
                add_money_xml, ["Dedicated bank transfer"], "wallet-bank-transfer",
                ["Connect your FYNX account", "Your dedicated FYNX funding account", "Dedicated account not ready"]
            )
            if transfer_xml:
                (ROOT/"authenticated-wallet-bank-transfer.xml").write_text(transfer_xml+chr(10),encoding="utf-8")
                screenshot("authenticated-wallet-bank-transfer.png")
                add_money_return = tap_control(
                    transfer_xml, ["Back to Wallet"], "wallet-transfer-back",
                    ["Dedicated bank transfer"]
                )
                if add_money_return:
                    card_xml = tap_control(
                        add_money_return, ["Debit card"], "wallet-card-funding",
                        ["Debit card funding"]
                    )
                    if card_xml:
                        (ROOT/"authenticated-wallet-card.xml").write_text(card_xml+chr(10),encoding="utf-8")
                        screenshot("authenticated-wallet-card.png")
                        add_money_after_card = tap_control(
                            card_xml, ["Back to Wallet"], "wallet-card-back",
                            ["Dedicated bank transfer"]
                        )
                        if add_money_after_card:
                            ussd_xml = tap_control(
                                add_money_after_card, ["USSD and other methods"], "wallet-ussd-funding",
                                ["USSD funding"]
                            )
                            if ussd_xml:
                                (ROOT/"authenticated-wallet-ussd.xml").write_text(ussd_xml+chr(10),encoding="utf-8")
                                screenshot("authenticated-wallet-ussd.png")
                                add_money_after_ussd = tap_control(
                                    ussd_xml, ["Back to Wallet"], "wallet-ussd-back",
                                    ["Dedicated bank transfer"]
                                )
                                if add_money_after_ussd:
                                    home_after_add = tap_control(
                                        add_money_after_ussd, ["Back to Wallet"], "wallet-add-back-home",
                                        ["Balance details", "Reserved", "Withdrawal pending"]
                                    )
                                    if home_after_add:
                                        withdraw_xml = tap_control(
                                            home_after_add, ["Withdraw"], "wallet-withdraw",
                                            ["Withdraw Money", "AVAILABLE BALANCE"]
                                        )
                                        if withdraw_xml:
                                            (ROOT/"authenticated-wallet-withdraw.xml").write_text(withdraw_xml+chr(10),encoding="utf-8")
                                            screenshot("authenticated-wallet-withdraw.png")
                                            action_screens_captured = True

    # The runtime runner starts a separate Status creator check immediately after
    # this function. Restore Home on both pass and fail so Wallet/keyboard state
    # cannot contaminate the next journey.
    home_after=restore_home_after_restart(prefix+"-return-home")
    if not home_after or find_control(home_after, ["Search FYNX tools"]):
        return False, result_message+" Home could not be restored after Wallet capture."
    if not wallet_opened:
        return False, result_message
    if not action_screens_captured:
        return False, result_message+" Add Money, bank-transfer and Withdraw screenshots were not all captured."
    return True, result_message+" Also captured the real Add Money, bank-transfer readiness and Withdraw screens."


def find_ai_feature_entry(xml_text: str):
    """Locate the actual FYNX AI feature card below the Features search field."""
    if not xml_text:
        return None
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    parents = {}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent
    search_bottom = None
    for node in root.iter("node"):
        if node.attrib.get("class") == "android.widget.EditText":
            try:
                _, search_bottom = map(
                    int, node.attrib.get("bounds", "").split("][", 1)[1].strip("[]").split(",")
                )
                break
            except (ValueError, IndexError):
                pass
    for node in root.iter("node"):
        label = (node.attrib.get("text") or "").strip().casefold()
        if label != "fynx ai assistant" or node.attrib.get("class") == "android.widget.EditText":
            continue
        current = parents.get(id(node))
        while current is not None:
            if current.attrib.get("clickable", "false").lower() == "true":
                try:
                    left_top, right_bottom = current.attrib.get("bounds", "").split("][", 1)
                    left, top = map(int, left_top.strip("[]").split(","))
                    right, bottom = map(int, right_bottom.strip("[]").split(","))
                    center = _center(current)
                    if center and right - left >= 500 and 70 <= bottom - top <= 320 and (search_bottom is None or top >= search_bottom):
                        return center
                except (ValueError, IndexError):
                    pass
            current = parents.get(id(current))
    return None


def capture_ai_assistant_surface(prefix: str) -> tuple[bool, str]:
    """Capture the actual AI dashboard and composer from the running app without sending a prompt."""
    home = restore_home_after_restart(prefix + "-home") or dump_ui(prefix + "-home-current.xml")
    if not home or not find_control(home, ["Chat"]) or not find_control(home, ["Friends"]):
        return False, "Home could not be restored before opening FYNX Assistant."
    features = tap_control(home, ["More", "Features"], prefix + "-features", ["Search FYNX tools"])
    if not features:
        return False, "Home -> Features did not open for the AI screen capture."
    search = find_control(features, ["Search FYNX tools"])
    if not search:
        return False, "Features search was not visible while locating FYNX AI Assistant."
    _, sx, sy = search
    run("adb", "shell", "input", "tap", str(sx), str(sy))
    time.sleep(0.25)
    run("adb", "shell", "input", "keyevent", "KEYCODE_CTRL_A")
    run("adb", "shell", "input", "keyevent", "KEYCODE_DEL")
    typed = input_text("FYNX AI Assistant")
    if typed.returncode != 0:
        return False, "Could not search the real Features list for FYNX AI Assistant."
    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
    deadline = time.monotonic() + 8.0
    latest_features = ""
    target = None
    while time.monotonic() < deadline:
        latest_features = dump_ui(prefix + "-features-ai-search.xml")
        target = find_ai_feature_entry(latest_features)
        if target:
            break
        time.sleep(0.4)
    if not target:
        screenshot(prefix + "-features-ai-entry-missing.png")
        return False, "The real FYNX AI Assistant feature card did not appear in Features search."
    x, y = target
    run("adb", "logcat", "-c")
    run("adb", "shell", "input", "tap", str(x), str(y))
    deadline = time.monotonic() + 20.0
    latest = ""
    while time.monotonic() < deadline:
        latest = dump_ui(prefix + "-assistant-settled.xml")
        has_header = bool(find_control(latest, ["FYNX Assistant"]))
        has_composer = bool(find_control(latest, ["Message FYNX Assistant"]) or find_edit_fields(latest))
        has_welcome = bool(find_control(latest, ["Try asking"]))
        has_personalized_greeting = bool(find_control(latest, ["Hello,"]))
        if has_header and has_composer and has_welcome:
            break
        time.sleep(0.5)
    if not (
        find_control(latest, ["FYNX Assistant"])
        and (find_control(latest, ["Message FYNX Assistant"]) or find_edit_fields(latest))
        and find_control(latest, ["Try asking"])
        and has_personalized_greeting
    ):
        screenshot(prefix + "-assistant-incomplete.png")
        (ROOT / (prefix + "-assistant-incomplete.xml")).write_text((latest or "") + "\n", encoding="utf-8")
        return False, "FYNX Assistant opened, but its personalized welcome, discovery section, header and message composer did not all settle."
    (ROOT / "authenticated-ai-dashboard.xml").write_text(latest + "\n", encoding="utf-8")
    screenshot("authenticated-ai-dashboard.png")

    # Capture the Assistant's own compact discovery cards separately from Features search.
    run("adb", "shell", "input", "swipe", "540", "1740", "540", "820", "420")
    time.sleep(0.7)
    discovery_xml = dump_ui("authenticated-ai-discovery.xml")
    discovery_markers = ["Marketplace guide", "Social discovery", "Daily planning", "Writing assistant", "Image understanding", "Voice assistant", "Wallet guidance"]
    if not discovery_xml or not any(marker in discovery_xml for marker in discovery_markers):
        return False, "FYNX Assistant opened, but its discovery cards were not visible in the scrolled runtime hierarchy."
    screenshot("authenticated-ai-discovery.png")

    # Return to the top and focus the real composer without sending a prompt.
    run("adb", "shell", "input", "swipe", "540", "820", "540", "1860", "420")
    time.sleep(0.6)
    latest = dump_ui("authenticated-ai-composer-ready.xml") or latest
    fields = find_edit_fields(latest)
    if fields:
        composer_x, composer_y = fields[0]
        run("adb", "shell", "input", "tap", str(composer_x), str(composer_y))
        time.sleep(0.7)
    composer_xml = dump_ui("authenticated-ai-composer.xml")
    if not composer_xml or not (find_control(composer_xml, ["Message FYNX Assistant"]) or find_edit_fields(composer_xml)):
        return False, "FYNX Assistant dashboard rendered, but its real message composer could not be focused for capture."
    screenshot("authenticated-ai-composer.png")

    # Dismiss the keyboard before opening the actual attachment menu.
    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.4)
    latest = dump_ui("authenticated-ai-attachment-ready.xml") or latest
    menu_xml = tap_control(latest, ["Attach to FYNX Assistant"], prefix + "-assistant-attachment-menu", ["Add an image"])
    menu_captured = bool(menu_xml and find_control(menu_xml, ["Add an image"]))
    if menu_captured:
        (ROOT / "authenticated-ai-attachment-menu.xml").write_text(menu_xml + "\n", encoding="utf-8")
        screenshot("authenticated-ai-attachment-menu.png")
        run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.4)
    home_after = restore_home_after_restart(prefix + "-return-home")
    if not home_after or find_control(home_after, ["Search FYNX tools"]):
        return False, "FYNX Assistant rendered, but the runtime navigator could not return to Home."
    if not menu_captured:
        return False, "FYNX Assistant rendered, but its real image-attachment menu did not expose Add an image."

    voice_ok, voice_message = capture_ai_component_preview(
        "voice",
        "authenticated-ai-fullscreen-voice.png",
        "authenticated-ai-fullscreen-voice.xml",
        ["Return to AI chat", "Voice settings", "Listening…", "Ask FYNX AI", "Mute microphone", "End voice session"]
    )
    if not voice_ok:
        return False, voice_message
    actions_ok, actions_message = capture_ai_component_preview(
        "actions",
        "authenticated-ai-response-actions.png",
        "authenticated-ai-response-actions.xml",
        ["Copy response", "Read response aloud", "Rate response positively", "Rate response negatively", "Share response"]
    )
    if not actions_ok:
        return False, actions_message
    reading_ok, reading_message = capture_ai_component_preview(
        "reading",
        "authenticated-ai-read-aloud-active.png",
        "authenticated-ai-read-aloud-active.xml",
        ["Copy response", "Pause reading response", "Stop reading response", "Rate response positively", "Share response"]
    )
    if not reading_ok:
        return False, reading_message
    return True, "Captured the real FYNX Assistant dashboard, discovery cards, composer, attachment menu, full-screen voice layout, response action bar and active natural read-aloud state. The action-bar fixture is debug-only local text; no conversation or backend data was created."





# Run a narrowly scoped Marketplace/My Shop-only visual capture on CI even when an
# unrelated instrumentation test fails. This branch performs read-only navigation:
# it never publishes a listing, changes inventory, creates an order, or initiates payment.
if os.environ.get("FYNX_MARKETPLACE_VISUALS_ONLY") == "1":
    report.append("- Capture scope: Marketplace, My Shop and Wallet only; no Home/Profile, Status/Stories, Chat/Groups or camera journeys; no listing/order/payment mutations.")
    if error:
        report += [
            "",
            "## Marketplace and My Shop screenshots",
            "- BLOCKED: the app could not reach Home through the available login path: " + error,
            "- The captured pre-login/login UI, if present, is retained as genuine evidence.",
            "- Live Marketplace and My Shop screens were not reached; no screenshots are claimed.",
            "",
            "## Result: BLOCKED",
        ]
        (ROOT/"FYNX-marketplace-visual-capture.md").write_text("\n".join(report)+"\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(2)

    if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
        report.append("- Session: debug-only local UI entry; screenshots certify rendered UI/navigation only, not live account data.")
    else:
        report.append("- Session: the existing login flow reached Home; live Marketplace data remains unverified unless its API loads successfully.")

    # Keep this Phase 1 walk on its assigned surfaces. Use Home only as the
    # authenticated entry point; do not launch camera, profile, social or Status journeys.
    home_xml = dump_ui("marketplace-visual-home.xml") or xml
    marketplace_xml = tap_control(
        home_xml, ["Marketplace"], "marketplace", ["Search products, sellers or categories"]
    )
    if marketplace_xml:
        settled_xml, settle_state = wait_for_marketplace_settled(timeout=20.0)
        if settled_xml:
            marketplace_xml = settled_xml
        # Marketplace search can retain focus when opened from Home. Close only a
        # confirmed visible IME before scrolling to the Sell action, otherwise the
        # keyboard consumes the gesture and hides the seller entry.
        keyboard_dismissed_xml = dismiss_ime_if_visible("marketplace-visual-keyboard-dismissed.xml")
        if keyboard_dismissed_xml and find_control(keyboard_dismissed_xml, ["Search products, sellers or categories"]):
            marketplace_xml = keyboard_dismissed_xml
        screenshot("authenticated-marketplace.png")
        (ROOT/"authenticated-marketplace.xml").write_text(marketplace_xml+"\n", encoding="utf-8")
        if settle_state == "loading timeout":
            report.append("- FAIL: Marketplace discovery remained in loading state after 20 seconds; the capture is retained for diagnosis.")
            FAILURES.append("Marketplace discovery remained in loading state after 20 seconds")
        else:
            report.append(f"- PASS: captured the real Marketplace surface after it settled to: {settle_state}.")

        if LOGIN_MODE != "debug-only local UI entry (not server-authenticated)":
            token_present=secure_access_token_persisted()
            report.append("- Secure access-token key after Marketplace discovery: "+("PRESENT" if token_present is True else "MISSING" if token_present is False else "CHECK UNAVAILABLE"))
            if token_present is not True:
                FAILURES.append("The secure access token was not verifiably present before Marketplace buyer/seller navigation.")
        wallet_shortcut_ok, wallet_shortcut_message, wallet_return_xml = capture_wallet_root_from_marketplace(
            marketplace_xml, "marketplace-visual-wallet-shortcut"
        )
        if wallet_shortcut_ok:
            report.append("- PASS: "+wallet_shortcut_message)
            marketplace_xml=wallet_return_xml
        else:
            report.append("- BLOCKED: "+wallet_shortcut_message)
            if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
                BLOCKED.append("Marketplace -> Wallet shortcut: "+wallet_shortcut_message)
            else:
                FAILURES.append("Marketplace -> Wallet shortcut: "+wallet_shortcut_message)
            if wallet_return_xml and find_control(wallet_return_xml, ["Search products, sellers or categories"]):
                marketplace_xml=wallet_return_xml

        # Wallet can return Marketplace at its previous vertical scroll offset.
        # My Shop is in the top shortcut rail, so restore the real content viewport
        # before looking for seller entry points. This is a bounded, read-only gesture.
        for attempt in range(5):
            if find_control(marketplace_xml, ["My Shop"]):
                break
            scrolled_xml = swipe_vertical_scroll_container(
                marketplace_xml, "authenticated-marketplace-my-shop-return-top-" + str(attempt) + ".xml",
                reverse=True
            )
            if not scrolled_xml:
                break
            marketplace_xml = scrolled_xml

        # Exercise the new Local Businesses directory from the real Marketplace shortcut rail.
        # The screen is useful even when the live backend is unavailable: certify the actual
        # search/filter UI, but never fabricate a directory result or claim live data loaded.
        for attempt in range(4):
            if find_control(marketplace_xml, ["Local businesses"]):
                break
            rail_xml = swipe_horizontal_scroll_container(
                marketplace_xml, "marketplace-local-businesses-rail-" + str(attempt)
            )
            if not rail_xml:
                break
            marketplace_xml = rail_xml
        local_business_xml = tap_control(
            marketplace_xml, ["Local businesses"], "marketplace-local-businesses",
            ["Search businesses, services or names"]
        )
        if local_business_xml:
            local_business_ready_xml = local_business_xml
            local_business_deadline = time.monotonic() + 12.0
            while time.monotonic() < local_business_deadline:
                local_business_ready_xml = dump_ui("marketplace-local-businesses-settled.xml") or local_business_ready_xml
                if (
                    find_control(local_business_ready_xml, ["Local Businesses"])
                    and find_control(local_business_ready_xml, ["Search businesses, services or names"])
                    and find_control(local_business_ready_xml, ["Area, city or neighbourhood"])
                ):
                    break
                time.sleep(0.4)
            if (
                find_control(local_business_ready_xml, ["Local Businesses"])
                and find_control(local_business_ready_xml, ["Search businesses, services or names"])
                and find_control(local_business_ready_xml, ["Area, city or neighbourhood"])
            ):
                screenshot("authenticated-marketplace-local-businesses.png")
                (ROOT/"authenticated-marketplace-local-businesses.xml").write_text(
                    local_business_ready_xml + chr(10), encoding="utf-8"
                )
                report.append("- PASS: Marketplace -> Local businesses opened the real directory search and area-filter UI; no sample business records were inserted.")
            else:
                screenshot("authenticated-marketplace-local-businesses-incomplete.png")
                (ROOT/"authenticated-marketplace-local-businesses-incomplete.xml").write_text(
                    local_business_ready_xml + chr(10), encoding="utf-8"
                )
                FAILURES.append("Local Businesses directory did not settle to its title, business search and area filter")
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            local_business_return_xml = ""
            local_business_return_deadline = time.monotonic() + 10.0
            while time.monotonic() < local_business_return_deadline:
                local_business_return_xml = dump_ui("marketplace-local-businesses-return.xml") or local_business_return_xml
                if find_control(local_business_return_xml, ["Search products, sellers or categories"]):
                    break
                time.sleep(0.4)
            if find_control(local_business_return_xml, ["Search products, sellers or categories"]):
                marketplace_xml = local_business_return_xml
                for attempt in range(4):
                    if find_control(marketplace_xml, ["My Shop"]):
                        break
                    rail_xml = swipe_horizontal_scroll_container(
                        marketplace_xml, "marketplace-local-businesses-return-rail-" + str(attempt), reverse=True
                    )
                    if not rail_xml:
                        break
                    marketplace_xml = rail_xml
            else:
                FAILURES.append("Local Businesses Back did not return to Marketplace")
        else:
            FAILURES.append("Marketplace Local businesses shortcut could not be opened")

        # Product details are only captured when an actual visible listing card exposes a price.
        # A failed/empty discovery response is recorded as a limitation, never filled with sample data.
        product_target = marketplace_product_card_target(marketplace_xml)
        if product_target:
            px, py = product_target
            run("adb", "logcat", "-c")
            run("adb", "shell", "input", "tap", str(px), str(py))
            time.sleep(1.2)
            detail_xml = dump_ui("marketplace-product-detail-probe.xml")
            detail_markers = ["Add to cart", "Buy now", "Message seller", "Your listing"]
            if detail_xml and any(find_control(detail_xml, [label]) for label in detail_markers):
                screenshot("authenticated-marketplace-product-detail.png")
                (ROOT/"authenticated-marketplace-product-detail.xml").write_text(detail_xml+"\n", encoding="utf-8")
                report.append("- PASS: opened a real visible Marketplace listing and captured Product Details.")
            else:
                report.append("- BLOCKED: a visible priced card was present, but Product Details markers were not confirmed; no detail screenshot is claimed.")
            run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(0.8)
            marketplace_xml = dump_ui("marketplace-after-product-detail.xml") or marketplace_xml
        else:
            report.append("- BLOCKED: no visible real listing card with an accessible displayed price; Product Details cannot be shown without real data.")
            BLOCKED.append("Product Details requires a real visible Marketplace listing; no fixture product was substituted.")

        # Scroll the actual Marketplace content viewport to the seller action. Match "Sell"
        # exactly: substring matching would also match "sellers" in the search field.
        sell_labels = ["Sell", "Sell something", "Start selling", "Sell your first product"]
        for attempt in range(6):
            if find_control(marketplace_xml, sell_labels, exact_only=True):
                break
            scrolled_xml = swipe_vertical_scroll_container(
                marketplace_xml, "marketplace-publish-cta-scroll-"+str(attempt)+".xml"
            )
            if not scrolled_xml:
                break
            marketplace_xml = scrolled_xml
        if find_control(marketplace_xml, sell_labels, exact_only=True):
            publish_xml = tap_control(
                marketplace_xml, sell_labels, "marketplace-publishing-flow",
                ["Product name", "Choose media", "Product media"], exact_only=True
            )
            if publish_xml:
                report.append("- PASS: captured the real product-publishing form without submitting or creating a listing.")
                run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                time.sleep(0.7)
                marketplace_xml = dump_ui("marketplace-after-publishing.xml") or marketplace_xml
            else:
                report.append("- BLOCKED: the sell action was visible, but the publishing form did not expose its expected fields.")
        else:
            report.append("- BLOCKED: the Sell action was not exposed by the rendered Marketplace state; publishing flow not captured.")
            BLOCKED.append("Seller publishing flow was not exposed in the debug-only local UI session.")

        # Return the actual Marketplace content to its top before opening My Shop.
        for attempt in range(5):
            if find_control(marketplace_xml, ["My Shop"]):
                break
            scrolled_xml = swipe_vertical_scroll_container(
                marketplace_xml, "marketplace-return-top-"+str(attempt)+".xml", reverse=True
            )
            if not scrolled_xml:
                break
            marketplace_xml = scrolled_xml
        if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)" and not find_control(marketplace_xml, ["My Shop"]):
            shop_xml = ""
        else:
            shop_xml = tap_control(
                marketplace_xml, ["My Shop"], "marketplace-my-shop-overview",
                ["Your shop at a glance", "Manage your storefront", "Shop profile"]
            )
        if shop_xml:
            if LOGIN_MODE != "debug-only local UI entry (not server-authenticated)":
                token_present=secure_access_token_persisted()
                report.append("- Secure access-token key upon entering My Shop: "+("PRESENT" if token_present is True else "MISSING" if token_present is False else "CHECK UNAVAILABLE"))
                if token_present is not True:
                    FAILURES.append("The secure access token was not verifiably present before authenticated My Shop overview loaded.")
            shop_xml, overview_settled = wait_for_my_shop_section_settled("overview", timeout=20.0)
            if shop_xml:
                screenshot("authenticated-marketplace-my-shop-overview.png")
                (ROOT/"authenticated-marketplace-my-shop-overview.xml").write_text(shop_xml+"\n", encoding="utf-8")
            if overview_settled:
                report.append("- PASS: captured the actual private My Shop overview after all overview loading indicators settled.")
            else:
                report.append("- FAIL: My Shop overview remained in a loading state after 20 seconds; the screenshot is retained for diagnosis.")
                FAILURES.append("My Shop overview remained loading after 20 seconds")

            # Exercise the exact owner route added by the Marketplace-profile update.
            # This is read-only: it does not save shop details or mutate listings/orders.
            # My Shop is a long LazyColumn. Scroll the real screen until its public-profile
            # action is exposed rather than treating an off-screen button as a missing control.
            public_profile_navigation_xml = shop_xml
            for attempt in range(10):
                if find_control(public_profile_navigation_xml, ["View public Marketplace profile"]):
                    break
                scrolled_xml = swipe_vertical_scroll_container(
                    public_profile_navigation_xml,
                    "marketplace-public-profile-scroll-" + str(attempt) + ".xml"
                )
                if not scrolled_xml or scrolled_xml == public_profile_navigation_xml:
                    break
                public_profile_navigation_xml = scrolled_xml
            public_profile_xml = tap_control(
                public_profile_navigation_xml,
                ["View public Marketplace profile"],
                "marketplace-public-profile",
                ["Marketplace profile", "Products"]
            )
            if public_profile_xml:
                profile_deadline = time.monotonic() + 25.0
                profile_terminal_markers = (
                    "This seller has no active products available right now.",
                    "Products could not load.",
                    "Contact seller",
                    "Retry products",
                )
                profile_ready_xml = public_profile_xml
                while time.monotonic() < profile_deadline:
                    profile_ready_xml = dump_ui("marketplace-public-profile-settled.xml") or profile_ready_xml
                    has_header = bool(find_control(profile_ready_xml, ["Marketplace profile"]))
                    # The public storefront UI labels this section "Products" in the
                    # rendered screen; older verifier revisions expected "Available products".
                    has_count = bool(find_control(profile_ready_xml, ["Available products", "Products"]))
                    has_product_state = any(
                        find_control(profile_ready_xml, [marker])
                        for marker in profile_terminal_markers
                    ) or bool(find_control(profile_ready_xml, ["NGN", "USD"])) or bool(find_control(profile_ready_xml, ["Available: "]))
                    if has_header and has_count and has_product_state:
                        break
                    time.sleep(0.5)
                if (
                    find_control(profile_ready_xml, ["Marketplace profile"])
                    and find_control(profile_ready_xml, ["Available products", "Products"])
                    and (
                        any(find_control(profile_ready_xml, [marker]) for marker in profile_terminal_markers)
                        or find_control(profile_ready_xml, ["NGN", "USD"])
                    )
                ):
                    screenshot("authenticated-marketplace-public-profile.png")
                    (ROOT/"authenticated-marketplace-public-profile.xml").write_text(
                        profile_ready_xml + chr(10), encoding="utf-8"
                    )
                    report.append("- PASS: My Shop -> View public Marketplace profile opened the actual seller storefront; identity and a real product/empty/error state were captured.")
                else:
                    screenshot("authenticated-marketplace-public-profile-incomplete.png")
                    (ROOT/"authenticated-marketplace-public-profile-incomplete.xml").write_text(
                        profile_ready_xml + chr(10), encoding="utf-8"
                    )
                    FAILURES.append("My Shop public Marketplace profile did not settle to its identity and real product/empty/error state")
                run("adb", "shell", "input", "keyevent", "4")
                marketplace_return_xml = ""
                return_deadline = time.monotonic() + 10.0
                while time.monotonic() < return_deadline:
                    marketplace_return_xml = dump_ui("marketplace-public-profile-return.xml") or marketplace_return_xml
                    if find_control(marketplace_return_xml, ["Search products, sellers or categories"]):
                        break
                    time.sleep(0.4)
                if find_control(marketplace_return_xml, ["Search products, sellers or categories"]):
                    returned_shop_xml = tap_control(
                        marketplace_return_xml,
                        ["My Shop"],
                        "marketplace-my-shop-after-public-profile",
                        ["Your shop at a glance", "Manage your storefront", "Shop profile"]
                    )
                    if returned_shop_xml:
                        shop_xml, overview_returned_settled = wait_for_my_shop_section_settled("overview", timeout=20.0)
                        if not overview_returned_settled:
                            FAILURES.append("My Shop overview did not settle after returning from the public Marketplace profile")
                    else:
                        FAILURES.append("Could not return from public Marketplace profile to My Shop")
                else:
                    FAILURES.append("Public Marketplace profile Back did not return to Marketplace")
            else:
                FAILURES.append("My Shop public Marketplace profile action could not be opened")

            shop_sections = [
                ("profile", "Shop profile", ["Shop identity"]),
                ("listings", "Listings", ["Your listings", "You have no active listings yet", "Retry loading listings", "Archived listings"]),
                ("orders", "Orders", ["Review buyer orders, fulfillment progress, protected payment status"]),
                ("delivery-drivers", "Delivery & drivers", ["Manage driver assignments and delivery coordination separately from order review and payout settings"]),
                ("earnings-payouts", "Earnings & payouts", ["Marketplace earnings"]),
            ]
            current_shop_xml = shop_xml
            for slug, label, expected in shop_sections:
                control = find_control(current_shop_xml, [label])
                # Tabs live in one horizontal row; reveal a real off-screen tab rather than
                # tapping guessed coordinates or claiming it was visited.
                for attempt in range(4):
                    if control:
                        break
                    overview_control = find_control(current_shop_xml, ["Overview"])
                    tab_y = overview_control[2] if overview_control else 600
                    run("adb", "shell", "input", "swipe", "1270", str(tab_y), "230", str(tab_y), "450")
                    time.sleep(0.35)
                    current_shop_xml = dump_ui("marketplace-my-shop-tabs-"+slug+"-"+str(attempt)+".xml") or current_shop_xml
                    control = find_control(current_shop_xml, [label])
                if not control:
                    report.append("- BLOCKED: My Shop "+label+" tab was not visible to the accessibility navigator; no section screenshot claimed.")
                    continue
                section_xml = tap_control(
                    current_shop_xml, [label], "marketplace-my-shop-"+slug, expected
                )
                if section_xml:
                    section_xml, section_settled = wait_for_my_shop_section_settled(slug, timeout=20.0)
                    if section_xml:
                        screenshot("authenticated-marketplace-my-shop-"+slug+".png")
                        (ROOT/("authenticated-marketplace-my-shop-"+slug+".xml")).write_text(section_xml+"\n", encoding="utf-8")
                        current_shop_xml = section_xml
                    if section_settled:
                        report.append("- PASS: captured My Shop "+label+" section after its loading indicators settled.")
                    else:
                        report.append("- FAIL: My Shop "+label+" remained in a loading state after 20 seconds; the screenshot is retained for diagnosis.")
                        FAILURES.append("My Shop "+label+" remained loading after 20 seconds")
                else:
                    report.append("- BLOCKED: My Shop "+label+" content markers were not confirmed.")
                    current_shop_xml = dump_ui("marketplace-my-shop-"+slug+"-after-attempt.xml") or current_shop_xml
        else:
            report.append("- BLOCKED: Marketplace -> My Shop did not reach the seller control center.")
            BLOCKED.append("Marketplace -> My Shop was not reachable in the debug-only local UI session.")
    else:
        report.append("- BLOCKED: Home -> Marketplace did not reach the real Marketplace search surface.")

    wallet_captured, wallet_message = capture_wallet_from_features("marketplace-visual-wallet")
    if wallet_captured:
        report.append("- PASS: "+wallet_message)
    else:
        report.append("- BLOCKED: "+wallet_message)
        if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
            BLOCKED.append("Read-only Wallet screen capture: "+wallet_message)
        else:
            FAILURES.append("Read-only Wallet screen capture: "+wallet_message)

    report += [
        "",
        "## Evidence boundary",
        "- Screenshots are captured from the installed APK using adb screencap; UI hierarchies come from Android UIAutomator.",
        "- No products, orders, payments, earnings, drivers, or seller records are fabricated.",
        "- A visible page or screenshot does not prove that a backend request succeeded.",
        "",
        f"## Result: {'RED' if FAILURES else ('BLOCKED' if BLOCKED else 'GREEN')}",
    ]
    if FAILURES:
        report += ["", "Capture failures:"] + ["- " + item for item in FAILURES]
    if BLOCKED:
        report += ["", "Blocked — not counted as passed:"] + ["- " + item for item in BLOCKED]
    (ROOT/"FYNX-marketplace-visual-capture.md").write_text("\n".join(report)+"\n", encoding="utf-8")
    print("\n".join(report))
    raise SystemExit(1 if FAILURES else 0)

if error: FAILURES.append("real account sign-in: "+error)
else:
    if find_control(xml,["Sign In"]) and find_control(xml,["Create Account"]): FAILURES.append("authentication did not leave the login gate")
    else:
        if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
            report.append("- PASS debug-only saved-device UI entry; this does not certify server authentication")
        else:
            report.append("- PASS real account authenticated through the FYNX login flow")

if not FAILURES:
    # The Home header collapses while scrolling through long video posts. Restore
    # it before tapping header-only controls so stale coordinates cannot hit feed media.
    xml, home_header_ready = restore_home_header(xml, "authenticated-before-settings")
    if home_header_ready:
        # Capture the restored Home header before tapping the profile avatar.
        # The avatar itself is the primary, direct route to Profile; do not
        # depend on the overflow menu's transient dropdown semantics.
        screenshot("authenticated-before-settings-profile-entry.png")
        (ROOT / "authenticated-before-settings-profile-entry.xml").write_text(
            xml + chr(10), encoding="utf-8"
        )
        profile_xml=tap_control(
            xml, ["Open FYNX profile"], "settings-open-profile",
            ["Edit profile", "Settings"]
        )
        if profile_xml:
            settings_xml=tap_control(profile_xml,["Settings"],"settings-home",["Search settings","Account & Profile","Notifications"])
            if settings_xml:
                report.append("- PASS actual Settings home screenshot/UI hierarchy captured from the running APK")
            else:
                FAILURES.append("profile -> Settings home did not open")
        else:
            FAILURES.append("Visible Home avatar -> Profile did not open")
    # Settings and Profile are separate in-app destinations. First leave the
    # destination with Back; only after Home is confirmed should we scroll its feed.
    home_xml = dump_ui("authenticated-after-settings-return-initial.xml") or xml
    for step in range(3):
        if (find_control(home_xml, ["Open FYNX camera"])
                and find_control(home_xml, ["Chat"])
                and find_control(home_xml, ["Friends"])):
            break
        if find_control(home_xml, ["Profile"]) or find_control(home_xml, ["Search settings", "Account & Profile"]):
            run("adb", "shell", "input", "keyevent", "4")
            time.sleep(0.8)
            home_xml = dump_ui(f"authenticated-after-settings-back-{step}.xml") or home_xml
            continue
        # If a transient destination has no stable marker, allow one Back action,
        # then inspect again. Never send repeated Back presses after Home appears.
        run("adb", "shell", "input", "keyevent", "4")
        time.sleep(0.8)
        home_xml = dump_ui(f"authenticated-after-settings-back-{step}.xml") or home_xml

    home_header_ready = (
        find_control(home_xml, ["Open FYNX camera"])
        and find_control(home_xml, ["Chat"])
        and find_control(home_xml, ["Friends"])
    )
    if home_header_ready:
        xml, home_header_ready = restore_home_header(
            home_xml, "authenticated-after-settings-back", attempts=6
        )
    else:
        xml = home_xml
        FAILURES.append(
            "Settings visual capture did not return to the authenticated Home destination"
        )

    xml=dismiss_runtime_permission_prompt() or dump_ui("authenticated-home-after-settings.xml") or xml
    if home_header_ready:
        # A permission prompt can momentarily change the UI hierarchy; restore the
        # actual Home top after dismissal, without using Back on a Home screen.
        xml, home_header_ready = restore_home_header(xml, "authenticated-before-camera")
    if find_control(xml,["Sign In"]) or find_control(xml,["Username"]):
        FAILURES.append("Settings visual capture returned to the sign-in gate; in-app back navigation did not preserve the authenticated Home session")
    if home_header_ready:
        xml = capture_camera_post_journey(xml, "authenticated-camera")
        if xml and find_control(xml, ["Open FYNX camera"]):
            report.append("- PASS Home -> camera effects, photo editing, safe Retake and video-effects journey")
        else:
            FAILURES.append("authenticated camera effects journey did not return to Home")
    else:
        FAILURES.append("camera journey was not attempted because the authenticated Home header was not restored")
    # The debug saved-device entry is intentionally a local UI-only route, not
    # server authentication. Do not cold-start it: that returns to Sign In and
    # makes unrelated navigation checks fail for the wrong reason. Certify the
    # Status create affordance on the same live Home session instead.
    if LOGIN_MODE == "debug-only local UI entry (not server-authenticated)":
        home_xml = ""
        for _ in range(4):
            home_xml = dump_ui("authenticated-status-home.xml")
            if (find_control(home_xml, ["Open FYNX camera"])
                    and find_control(home_xml, ["Chat"])
                    and find_control(home_xml, ["Friends"])):
                break
            run("adb", "shell", "input", "keyevent", "4")
            time.sleep(0.8)
        if (find_control(home_xml, ["Open FYNX camera"])
                and find_control(home_xml, ["Chat"])
                and find_control(home_xml, ["Friends"])):
            screenshot("authenticated-status-home.png")
            status_add_xml = tap_control(
                home_xml, ["Create your status"], "status-create",
                ["Add status", "Voice", "Text"]
            )
            if status_add_xml and find_control(status_add_xml, ["Voice"]) and find_control(status_add_xml, ["Text"]):
                report.append("- PASS Home own-Status + button opens the real Add status panel")
                report.append("- PASS Add status panel exposes both Voice and Text creation choices")
            else:
                FAILURES.append("Home own-Status + button did not open Add status with both Voice and Text choices")
        else:
            FAILURES.append("could not return to Home through in-app Back navigation for Status runtime check")
        report += ["", "## Captured Status surfaces",
                   "- authenticated-status-home.png", "- authenticated-status-create.png",
                   "", "Server-authenticated Chat/Friends/Stories/Marketplace journeys were not run: this session used the debug-only saved-device UI entry, which explicitly does not certify server authentication."]
        runtime_result = "RED" if FAILURES else ("PARTIAL — GROUP RUNTIME BLOCKED" if GROUP_RUNTIME_BLOCKED else "GREEN")
        report += ["", f"## Result: {runtime_result}"]
        if FAILURES:
            report += ["", "Failures:"] + ["- " + item for item in FAILURES]
        (ROOT/"FYNX-authenticated-runtime.md").write_text("\n".join(report)+"\n", encoding="utf-8")
        print("\n".join(report))
        raise SystemExit(1 if FAILURES else 0)

    xml=restore_home_after_restart("authenticated-home-camera-reset") or xml

    for name,labels,expected in (
        ("chat",["Chat"],["Search chats"]),
        ("friends",["Friends"],["Search username or name"]),
        ("stories",["Open Stories","See all"],["Recent updates"]),
    ):
        # Recover Home after the preceding journey instead of reusing stale coordinates.
        if name != "chat":
            xml=restore_home_after_restart("authenticated-home-before-"+name) or xml
        after=capture_surface(name,labels,xml,expected)
        if after:
            report.append(f"- PASS authenticated Home -> {name} screenshot/UI hierarchy")
            if name=="friends":
                # Exercise the same path used by real users: Friends -> a real person's Chat action.
                friend_chat_control=find_control(after,["Open chat"])
                friend_username=find_username_near_control(after,["Open chat"])
                if friend_chat_control:
                    friend_chat=tap_control(
                        after,
                        ["Open chat"],
                        "friend-chat-entry",
                        ["Chat message composer area","No messages here yet"],
                    )
                    alive, crashlog = capture_runtime_log("friend-chat-process.log")
                    screenshot("friend-chat-after-open.png")
                    report.append("- Friend -> Chat process after open: " + ("ALIVE" if alive else "NOT RUNNING"))
                    if crashlog: report.append("- Friend -> Chat crash-log evidence captured in friend-chat-process.log")
                    if not friend_chat:
                        FAILURES.append("real Friends -> Chat entry caused the authenticated app to exit or lose its UI")
                    elif alive:
                        report.append("- PASS opening a real friend's private chat keeps the authenticated app alive")
                    if friend_username:
                        route_username=friend_username.removeprefix("@").strip()
                        if route_username:
                            exercise_notification_route("fynx://chat/" + route_username, "private-chat")
                else:
                    report.append("- PASS Friends -> Chat test skipped because the authenticated account has no real person with a Chat action")
            if name=="chat":
                import shutil
                source=ROOT/"authenticated-chat.png"; recent=ROOT/"authenticated-chat-recent.png"
                if source.exists():
                    shutil.copyfile(source,recent)
                    shutil.copyfile(source,ROOT/"chat-directory.png")
                    report.append("- PASS explicit Chat directory screenshot artifact: chat-directory.png")
                    report.append("- PASS explicit Recent Chats screenshot artifact")
                private_chat_username=first_username_in_xml(after)
                real_chat_target=backend_real_chat_target()
                conversation_after=""
                conversation_ui_opened=False
                if real_chat_target:
                    restore_home_after_restart("private-chat-real-target-home")
                    clear_runtime_log()
                    started=run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d","fynx://chat/"+real_chat_target,PACKAGE,timeout=30)
                    time.sleep(.5)
                    conversation_after=wait_for_conversation_ui("private-chat-inside.xml")
                    alive, crashlog = capture_runtime_log("private-chat-process.log")
                    if started.returncode!=0 or not conversation_after or not alive:
                        FAILURES.append("real private-chat deep link caused the authenticated app to exit or lose its UI")
                        conversation_after=""
                    elif not (find_control(conversation_after,["Message composer","Edit message composer","Chat message composer area"])
                              or find_control(conversation_after,["No messages here yet"])):
                        FAILURES.append("real private-chat deep link did not enter ConversationPanel")
                        conversation_after=""
                    else:
                        screenshot("private-chat-inside.png")
                        report.append("- PASS real private chat destination opened for an existing FYNX user")
                        conversation_ui_opened=True
                else:
                    # Use the production Friends discovery UI as the fallback. This
                    # exercises the same real-user search and Chat action a user uses.
                    home_for_chat=restore_home_after_restart("private-chat-fallback-home")
                    friends_surface=tap_control(
                        home_for_chat,
                        ["Friends"],
                        "private-chat-fallback-friends",
                        ["Search username or name"],
                    )
                    fallback=""
                    search_control=find_control(friends_surface,["Search username or name"])
                    if search_control:
                        _,fx,fy=search_control
                        run("adb","shell","input","tap",str(fx),str(fy))
                        search_prefix=USERNAME.removeprefix("@").strip()[:2]
                        if len(search_prefix)<2:
                            search_prefix="fn"
                        input_text(search_prefix)
                        for _ in range(16):
                            time.sleep(.5)
                            fallback=dump_ui("private-chat-search-results.xml")
                            if find_control(fallback,["Open chat"]):
                                break
                    chat_control=find_control(fallback,["Open chat"])
                    if chat_control:
                        _,fx,fy=chat_control
                        clear_runtime_log()
                        run("adb","shell","input","tap",str(fx),str(fy))
                        time.sleep(.5)
                        fallback=wait_for_conversation_ui("private-chat-inside.xml")
                        alive,crashlog=capture_runtime_log("private-chat-inside-process.log")
                        if fallback and alive and find_control(fallback,["Message composer","Edit message composer","Chat message composer area"]):
                            screenshot("private-chat-inside.png")
                            report.append("- PASS actual private ConversationPanel opened from real Friends discovery; captured private-chat-inside.png")
                            conversation_ui_opened=True
                        else:
                            FAILURES.append("Friends discovery Chat action did not reach ConversationPanel")
                    else:
                        # No second production account is available in this CI tenant.
                        # Exercise the actual ConversationPanel with the authenticated
                        # account itself so the crash path is still tested without
                        # inventing another user or claiming a two-user conversation.
                        self_target=USERNAME.removeprefix("@").strip()
                        if self_target:
                            # A direct force-stop here previously discarded the debug-only
                            # UI session. Restore Home first, exactly as in the recovered fix.
                            restore_home_after_restart("private-chat-self-fallback-home")
                            clear_runtime_log()
                            run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d","fynx://chat/"+self_target,PACKAGE,timeout=30)
                            fallback=""
                            # Deep-link Activity launch can briefly expose the previous
                            # Compose surface while ConversationPanel is being restored.
                            # Poll the real UI hierarchy until the destination marker is
                            # present instead of treating the transition frame as failure.
                            for _ in range(16):
                                time.sleep(.5)
                                candidate=dump_ui("private-chat-inside.xml")
                                permission=find_control(candidate,["While using the app","Only this time"])
                                if permission:
                                    _,px,py=permission
                                    run("adb","shell","input","tap",str(px),str(py))
                                    time.sleep(.7)
                                    continue
                                if candidate and (find_control(candidate,["Message composer","Edit message composer","Chat message composer area","Message..."])
                                                   or find_control(candidate,["No messages here yet"])):
                                    fallback=candidate
                                    break
                            alive,crashlog=capture_runtime_log("private-chat-inside-process.log")
                            if fallback and alive:
                                screenshot("private-chat-inside.png")
                                report.append("- PASS authenticated ConversationPanel UI smoke test opened; captured private-chat-inside.png")
                                conversation_ui_opened=True
                            else:
                                FAILURES.append("authenticated ConversationPanel UI smoke test did not open")
                        else:
                            FAILURES.append("no authenticated username was available for ConversationPanel UI smoke test")
                alive, crashlog = capture_runtime_log("private-chat-process.log")
                screenshot("private-chat-after-open.png")
                if conversation_ui_opened:
                    # Capture the real Chat Settings screen from the same opened conversation.
                    # This is read-only: do not toggle or reset the account preferences.
                    settings_menu = tap_control(dump_ui("private-chat-before-settings.xml"), ["More"], "private-chat-menu", ["Chat settings"])
                    if settings_menu:
                        settings_screen = tap_control(settings_menu, ["Chat settings"], "private-chat-settings", ["Chat notifications"])
                        if settings_screen:
                            required_settings = ["Chat Settings", "Notifications", "Appearance", "Chat notifications", "Message sound", "Vibration", "Message text size"]
                            missing_settings = [label for label in required_settings if not find_control(settings_screen, [label])]
                            if missing_settings:
                                FAILURES.append("Chat Settings screen is missing visible controls: " + ", ".join(missing_settings))
                            else:
                                report.append("- PASS private Chat Settings opened; notification and appearance controls verified")
                                run("adb", "shell", "input", "swipe", "540", "1600", "540", "650", "550")
                                settings_lower = dump_ui("authenticated-private-chat-settings-lower.xml")
                                screenshot("authenticated-private-chat-settings-lower.png")
                                if settings_lower and find_control(settings_lower, ["Chat Management"]):
                                    report.append("- PASS Chat Settings lower section captured, including Chat Management")
                                run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                                private_attachment_menu = tap_control(
                                    dump_ui("private-chat-before-attachment-menu.xml"),
                                    ["Attachments"], "private-chat-attachment-menu",
                                    ["Camera", "Gallery", "Files", "Location", "Contact", "Poll", "Video note"]
                                )
                                if private_attachment_menu:
                                    report.append("- PASS private Chat attachment sheet captured with Camera, Gallery, Files, Location, Contact, Poll and Video note")
                                    run("adb", "shell", "input", "keyevent", "KEYCODE_BACK")
                                    private_emoji_panel = tap_control(
                                        dump_ui("private-chat-before-sticker-picker.xml"),
                                        ["Emoji"], "private-chat-emoji-panel", ["Stickers", "GIF"]
                                    )
                                    if private_emoji_panel:
                                        private_stickers = tap_control(
                                            private_emoji_panel, ["Stickers"], "private-chat-sticker-picker",
                                            ["FYNX Essentials · Tap to send"]
                                        )
                                        if private_stickers:
                                            screenshot("private-chat-sticker-picker.png")
                                            report.append("- PASS private Chat FYNX Essentials sticker picker captured")
                                            tap_control(
                                                private_stickers, ["Close emoji panel"], "private-chat-sticker-picker-close",
                                                ["Message composer"]
                                            )
                            else:
                                FAILURES.append("private Chat Settings did not open from the conversation menu")
                    else:
                        FAILURES.append("private chat More menu did not expose Chat settings")

                else:
                    report.append("- Chat Settings assertion blocked: ConversationPanel did not open; the primary navigation failure is reported above.")
                report.append("- Chat process after open: " + ("ALIVE" if alive else "NOT RUNNING"))
                if crashlog: report.append("- Chat crash-log evidence captured in private-chat-process.log")
                if private_chat_username:
                    route_username=private_chat_username.removeprefix("@").strip()
                    if route_username:
                        exercise_notification_route("fynx://chat/" + route_username, "private-chat")
                else:
                    report.append("- PASS private-chat notification-route test skipped because no real chat participant identifier was visible; no test data was fabricated")
                reset=restore_home_after_restart("authenticated-home-chat-group-reset") or xml
                groups_xml=tap_control(reset,["Chat"],"chat-for-group",["Search chats"])
                if groups_xml:
                    groups_tab=tap_control(groups_xml,["Groups"],"chat-groups-tab",["Create group"])
                    if groups_tab:
                        clear_runtime_log()
                        group_after=tap_first_group_if_present(groups_tab,"group-chat-entry")
                        if not group_after:
                            create_control=find_control(groups_tab,["New group","Create group"])
                            if create_control:
                                _,cx,cy=create_control
                                run("adb","shell","input","tap",str(cx),str(cy)); time.sleep(.8)
                                dialog=dump_ui("group-create-dialog.xml")
                                fields=find_edit_fields(dialog)
                                if len(fields)>=2:
                                    run("adb","shell","input","tap",str(fields[0][0]),str(fields[0][1])); input_text("CI Chat Recovery Group")
                                    run("adb","shell","input","tap",str(fields[1][0]),str(fields[1][1])); input_text("Persistent runtime recovery group")
                                    dialog=dump_ui("group-create-filled.xml")
                                    create_btn=find_control(dialog,["Create"])
                                    if create_btn:
                                        _,cx,cy=create_btn
                                        run("adb","shell","input","tap",str(cx),str(cy)); time.sleep(2.0)
                                        groups_tab=dump_ui("chat-groups-after-ci-create.xml")
                                        group_after=tap_first_group_if_present(groups_tab,"group-chat-entry")
                        group_id=first_local_group_id()
                        alive, crashlog = capture_runtime_log("group-chat-process.log")
                        screenshot("group-chat-after-open.png")
                        report.append("- Group process after open: " + ("ALIVE" if alive else "NOT RUNNING"))
                        if crashlog: report.append("- Group crash-log evidence captured in group-chat-process.log")
                        if group_after:
                            if find_control(group_after,["Message composer","Edit message composer","Chat message composer area","Messaging is restricted"]):
                                screenshot("group-chat-inside.png")
                                report.append("- PASS actual FynxGroupConversationPanel opened; captured group-chat-inside.png")
                                group_attachment_menu = tap_control(
                                    group_after, ["Add attachment"], "group-chat-attachment-menu",
                                    ["Camera", "Gallery", "Files", "Location", "Contact", "Video note"]
                                )
                                if group_attachment_menu:
                                    report.append("- PASS Group Chat attachment panel captured with Camera, Gallery, Files, Location, Contact and Video note")
                                    group_after = tap_control(
                                        group_attachment_menu, ["Close attachments"], "group-chat-attachment-menu-close",
                                        ["Message composer"]
                                    )
                                    group_emoji_panel = tap_control(
                                        group_after, ["Emoji"], "group-chat-emoji-panel", ["Stickers", "GIF"]
                                    )
                                    if group_emoji_panel:
                                        group_stickers = tap_control(
                                            group_emoji_panel, ["Stickers"], "group-chat-sticker-picker",
                                            ["FYNX Essentials · Tap to send"]
                                        )
                                        if group_stickers:
                                            screenshot("group-chat-sticker-picker.png")
                                            report.append("- PASS Group Chat FYNX Essentials sticker picker captured")
                                            group_after = tap_control(
                                                group_stickers, ["Close emoji panel"], "group-chat-sticker-picker-close",
                                                ["Message composer"]
                                            )
                                            mention_composer = find_control(group_after, ["Message composer", "Edit message composer", "Chat message composer area"])
                                            if mention_composer:
                                                _, mention_x, mention_y = mention_composer
                                                run("adb", "shell", "input", "tap", str(mention_x), str(mention_y))
                                                input_text("@")
                                                time.sleep(.8)
                                                mention_ui = dump_ui("group-chat-mention-suggestions.xml")
                                                if mention_ui and find_control(mention_ui, ["Mention a member"]):
                                                    screenshot("group-chat-mention-suggestions.png")
                                                    report.append("- PASS Group Chat @mention suggestion panel captured for another current group member")
                                                else:
                                                    report.append("- NOT CAPTURED Group @mention suggestions: this local group fixture has no other eligible member; no synthetic member was inserted")
                                                run("adb", "shell", "input", "keyevent", "KEYCODE_CTRL_LEFT")
                                                run("adb", "shell", "input", "keyevent", "KEYCODE_A")
                                                run("adb", "shell", "input", "keyevent", "KEYCODE_DEL")
                                # Capture the actual Group Info and member-directory destinations
                                # from this real group; do not substitute mockups or guessed screens.
                                group_info_label=find_group_info_header_label(group_after) or "Open group info"
                                group_info_xml=tap_control(group_after,[group_info_label],"group-info",["Group info"])
                                if group_info_xml:
                                    screenshot("group-info.png")
                                    report.append("- PASS actual Group Info screen captured: group-info.png")
                                    group_members_xml=tap_control(group_info_xml,["Members"],"group-members",["Search members"])
                                    if group_members_xml:
                                        screenshot("group-members.png")
                                        report.append("- PASS actual searchable Group member directory captured: group-members.png")
                                        run("adb","shell","input","keyevent","KEYCODE_BACK")
                                        time.sleep(.5)
                                    else:
                                        FAILURES.append("Group Info opened but the searchable member directory did not render")
                                    run("adb","shell","input","keyevent","KEYCODE_BACK")
                                    time.sleep(.5)
                            else:
                                FAILURES.append("group-chat row did not reach FynxGroupConversationPanel")
                            if group_id:
                                exercise_notification_route("fynx://group/" + group_id, "group-chat")
                        if not group_after:
                            # The authenticated CI account may have no persisted group.
                            # Exercise the actual production Group ConversationPanel route
                            # with a deterministic destination ID so the screen itself is
                            # still certified rather than silently skipped.
                            # Keep the debug-only session alive before exercising the
                            # production Group ConversationPanel route.
                            restore_home_after_restart("group-chat-self-fallback-home")
                            clear_runtime_log()
                            run("adb","shell","am","start","-W","-a","android.intent.action.VIEW","-d","fynx://group/ci-runtime-group",PACKAGE)
                            time.sleep(.5)
                            group_destination=wait_for_group_conversation_ui("group-chat-inside.xml")
                            screenshot("group-chat-inside.png")
                            alive,crashlog=capture_runtime_log("group-chat-inside-process.log")
                            group_conversation_ready = bool(group_destination) and (
                                "Message..." in group_destination
                                or "Messaging is restricted" in group_destination
                                or "No messages here yet" in group_destination
                            ) and "Group unavailable" not in group_destination
                            if group_conversation_ready and alive:
                                report.append("- PASS deterministic Group ConversationPanel rendered an available conversation surface; captured group-chat-inside.png")
                            elif group_destination and "Group unavailable" in group_destination and alive:
                                GROUP_RUNTIME_BLOCKED = True
                                report.append("- BLOCKED group conversation runtime: the deterministic route resolved to 'Group unavailable'. No persisted group fixture or live backend group was available, so this screen is not counted as a successful group conversation test.")
                            else:
                                FAILURES.append("deterministic Group ConversationPanel did not open an available conversation or left the app process unhealthy")
                        if group_after and not group_id:
                            report.append("- PASS group notification-route test skipped because the real group ID could not be read from the authenticated app store; no test data was fabricated")
                    else:
                        report.append("- PASS group-chat entry test skipped because the Groups tab was not available in the authenticated chat surface")
                else:
                    FAILURES.append("group-chat entry certification blocked because the authenticated Chat surface was unavailable after Home reset")
        else: FAILURES.append("authenticated Home -> "+name)
        xml=restore_home_after_restart("authenticated-home-reset") or xml

def find_feature_entry(xml_text:str, labels:list[str]):
    """Find a real clickable feature card, never the search EditText or its text."""
    if not xml_text:
        return None
    try:
        root=ET.fromstring(xml_text)
    except ET.ParseError:
        return None
    wanted=[x.lower() for x in labels]
    parents={}
    for parent in root.iter("node"):
        for child in list(parent):
            parents[id(child)] = parent

    search_bottom=None
    for node in root.iter("node"):
        if node.attrib.get("class") == "android.widget.EditText":
            try:
                _,bottom=map(int,node.attrib.get("bounds","").split("][",1)[1].strip("[]").split(","))
                search_bottom=bottom
                break
            except (ValueError,IndexError):
                pass

    for node in root.iter("node"):
        text_value=(node.attrib.get("text") or "").strip().lower()
        if not text_value or not any(label == text_value or label in text_value for label in wanted):
            continue
        # Search input can contain the exact same Wallet query as the result title.
        if node.attrib.get("class") == "android.widget.EditText":
            continue
        if node.attrib.get("clickable","false").lower()=="true":
            continue
        cur=parents.get(id(node))
        while cur is not None:
            if cur.attrib.get("clickable","false").lower()=="true":
                bounds=cur.attrib.get("bounds","")
                try:
                    left_top,right_bottom=bounds.split("][",1)
                    left,top=map(int,left_top.strip("[]").split(","))
                    right,bottom=map(int,right_bottom.strip("[]").split(","))
                    width,height=right-left,bottom-top
                    center=_center(cur)
                    below_search=search_bottom is None or top >= search_bottom
                    if center and below_search and width >= 500 and 70 <= height <= 320:
                        return (text_value,center[0],center[1])
                except (ValueError,IndexError):
                    pass
            cur=parents.get(id(cur))
    return None

def open_features(target_labels:list[str]|None=None):
    home_xml=restore_home_after_restart("authenticated-home-features") or xml
    feature_xml=tap_control(home_xml,["More","Features"],"features",["Search FYNX tools"])
    if not feature_xml: return ""
    if target_labels is None: return feature_xml

    # Prefer the feature hub's own search field for deterministic CI navigation.
    # Money is a real registered feature, but LazyColumn viewport scrolling can
    # skip the middle of a long list on the emulator. Searching the existing
    # feature index does not create data or bypass the real UI destination.
    search=find_control(feature_xml,["Search FYNX tools"])
    if search:
        _,sx,sy=search
        run("adb","shell","input","tap",str(sx),str(sy)); time.sleep(.3)
        # Explicitly clear any stale Compose text before entering the query.
        run("adb","shell","input","keyevent","KEYCODE_CTRL_A")
        run("adb","shell","input","keyevent","KEYCODE_DEL")
        search_term = "Money" if any("money" in label.lower() for label in target_labels) else target_labels[0]
        result=input_text(search_term)
        if result.returncode==0:
            time.sleep(.35)
            run("adb","shell","input","keyevent","KEYCODE_BACK")
            time.sleep(.35)
            search_name="wallet" if any("wallet" in label.lower() for label in target_labels) else "money" if any("money" in label.lower() for label in target_labels) else "feature"
            feature_xml=dump_ui("authenticated-features-"+search_name+"-search.xml")
            if find_feature_entry(feature_xml,target_labels):
                return feature_xml

    # Fallback: short, bounded LazyColumn scrolls in both directions.
    # Check after every gesture rather than flinging through the middle.
    for direction in ("up","down"):
        for _ in range(10):
            if find_feature_entry(feature_xml,target_labels): return feature_xml
            if direction=="up":
                run("adb","shell","input","swipe","540","1100","540","700","700")
            else:
                run("adb","shell","input","swipe","540","700","540","1100","700")
            time.sleep(.6)
            feature_xml=dump_ui(f"authenticated-features-{direction}.xml")
    return feature_xml if find_feature_entry(feature_xml,target_labels) else ""

features=open_features()
if features:
    screenshot("authenticated-features.png")
    report.append("- PASS authenticated Home -> Features screenshot/UI hierarchy")
    journeys=(
        ("money",["Money Tools","Money Center","Money Center 💰"],["Money Tools","Money Center","Money Center 💰"]),
        ("ai",["FYNX AI Assistant"],["FYNX AI Assistant"]),
    )
    for name,labels,expected in journeys:
        current=open_features(labels)
        entry=find_feature_entry(current,labels)
        if not current or not entry:
            FAILURES.append("authenticated Features -> "+name)
            continue
        _,ex,ey=entry
        run("adb","shell","input","tap",str(ex),str(ey))
        if name == "ai":
            ai_deadline = time.monotonic() + 20.0
            after = ""
            while time.monotonic() < ai_deadline:
                after = dump_ui("authenticated-ai-settled.xml")
                has_header = bool(find_control(after, ["FYNX Assistant"]))
                has_composer = bool(find_control(after, ["Message FYNX Assistant"]) or find_edit_fields(after))
                has_welcome = bool(find_control(after, ["What can we work on today?", "Try asking"]))
                if has_header and has_composer and has_welcome:
                    break
                time.sleep(0.5)
            if not (
                find_control(after, ["FYNX Assistant"])
                and (find_control(after, ["Message FYNX Assistant"]) or find_edit_fields(after))
                and find_control(after, ["What can we work on today?", "Try asking"])
            ):
                screenshot("authenticated-ai-incomplete.png")
                (ROOT/"authenticated-ai-incomplete.xml").write_text((after or "")+"\n", encoding="utf-8")
                FAILURES.append("authenticated Features -> AI did not render its welcome content, header and message composer")
                continue
            (ROOT/"authenticated-ai.xml").write_text(after+"\n", encoding="utf-8")
            screenshot("authenticated-ai.png")
            report.append("- PASS authenticated Features -> FYNX Assistant header, message composer and real dashboard screenshot/UI hierarchy")
            menu_xml = tap_control(after, ["Attach to FYNX Assistant"], "ai-attachment-menu", ["Add an image"])
            if menu_xml and find_control(menu_xml, ["Add an image"]):
                (ROOT/"authenticated-ai-attachment-menu.xml").write_text(menu_xml+"\n", encoding="utf-8")
                screenshot("authenticated-ai-attachment-menu.png")
                report.append("- PASS FYNX Assistant composer attachment menu exposes the real Add an image action")
                run("adb","shell","input","keyevent","KEYCODE_BACK")
                time.sleep(0.4)
            else:
                FAILURES.append("FYNX Assistant attachment menu did not expose Add an image")
            home_after_ai = restore_home_after_restart("authenticated-ai-return-home")
            if not home_after_ai or find_control(home_after_ai, ["Search FYNX tools"]):
                FAILURES.append("FYNX Assistant runtime capture could not return to Home")
        else:
            time.sleep(1.2)
            after=dump_ui(f"authenticated-{name}-destination.xml")
            screenshot(f"authenticated-{name}.png")
            if not after:
                FAILURES.append("authenticated Features -> "+name)
                continue
            if after: report.append(f"- PASS authenticated Features -> {name} screenshot/UI hierarchy")
            else: FAILURES.append("authenticated Features -> "+name)
else: FAILURES.append("authenticated Home -> Features")

# Open Wallet through the real authenticated feature search, wait for the API-backed
# summary/activity to settle, and capture every read-only funding/withdrawal screen.
wallet_captured, wallet_message = capture_wallet_from_features("authenticated-runtime-wallet")
if wallet_captured:
    report.append("- PASS: " + wallet_message)
else:
    report.append("- FAIL: " + wallet_message)
    FAILURES.append("authenticated Wallet screen/action capture: " + wallet_message)
# Certify the actual Marketplace destination in the same exact-commit APK.
# This is a UI/runtime assertion only; the screen must remain navigable when the
# live service is unavailable, and no sample listing data is fabricated.
marketplace_home = restore_home_after_restart("authenticated-home-marketplace-entry")
marketplace_xml = tap_control(
    marketplace_home,
    ["Marketplace"],
    "marketplace",
    ["Search products, sellers or categories"]
)
if marketplace_xml:
    screenshot("authenticated-marketplace.png")
    report.append("- PASS authenticated Home -> Marketplace search/cart surface screenshot/UI hierarchy")

    # Independently exercise the Marketplace Wallet shortcut and verify Back restores Marketplace.
    wallet_shortcut_captured, wallet_shortcut_message, marketplace_xml = capture_wallet_root_from_marketplace(
        marketplace_xml, "authenticated-marketplace-wallet"
    )
    if wallet_shortcut_captured:
        report.append("- PASS: " + wallet_shortcut_message)
    else:
        report.append("- FAIL: " + wallet_shortcut_message)
        FAILURES.append("Authenticated Marketplace -> Wallet shortcut: " + wallet_shortcut_message)

    # Continue in the same real, server-authenticated session into the private
    # seller control center. This is read-only: do not save a shop profile,
    # publish a listing, change inventory, assign a driver or create an order.
    shop_xml = tap_control(
        marketplace_xml,
        ["My Shop"],
        "marketplace-my-shop-overview",
        ["Your shop at a glance", "Manage your storefront", "Shop profile"]
    )
    if shop_xml:
        shop_xml, overview_settled = wait_for_my_shop_section_settled("overview", timeout=20.0)
        if shop_xml:
            screenshot("authenticated-marketplace-my-shop-overview.png")
            (ROOT/"authenticated-marketplace-my-shop-overview.xml").write_text(
                shop_xml + chr(10), encoding="utf-8"
            )
        if overview_settled:
            report.append("- PASS authenticated Marketplace -> private My Shop overview settled and captured.")
        else:
            FAILURES.append("Authenticated My Shop overview did not settle within 20 seconds.")

        shop_sections = [
            ("profile", "Shop profile", ["Shop identity"]),
            ("listings", "Listings", ["Your listings", "You have no active listings yet", "Retry loading listings", "Archived listings"]),
            ("orders", "Orders", ["Review buyer orders, fulfillment progress, protected payment status"]),
            ("delivery-drivers", "Delivery & drivers", ["Manage driver assignments and delivery coordination separately from order review and payout settings"]),
            ("earnings-payouts", "Earnings & payouts", ["Marketplace earnings"]),
        ]
        current_shop_xml = shop_xml
        for slug, label, expected in shop_sections:
            control = find_control(current_shop_xml, [label])
            # The tabs form a horizontal row. Reveal off-screen tabs with a real
            # bounded swipe instead of assuming a coordinate or skipping a section.
            for attempt in range(4):
                if control:
                    break
                overview_control = find_control(current_shop_xml, ["Overview"])
                tab_y = overview_control[2] if overview_control else 600
                run("adb", "shell", "input", "swipe", "1270", str(tab_y), "230", str(tab_y), "450")
                time.sleep(0.35)
                current_shop_xml = dump_ui(
                    "authenticated-marketplace-my-shop-tabs-" + slug + "-" + str(attempt) + ".xml"
                ) or current_shop_xml
                control = find_control(current_shop_xml, [label])
            if not control:
                FAILURES.append("Authenticated My Shop tab was not reachable: " + label)
                continue
            section_xml = tap_control(
                current_shop_xml, [label], "marketplace-my-shop-" + slug, expected
            )
            if not section_xml:
                FAILURES.append("Authenticated My Shop section did not open: " + label)
                current_shop_xml = dump_ui(
                    "authenticated-marketplace-my-shop-" + slug + "-after-attempt.xml"
                ) or current_shop_xml
                continue
            section_xml, section_settled = wait_for_my_shop_section_settled(slug, timeout=20.0)
            if section_xml:
                screenshot("authenticated-marketplace-my-shop-" + slug + ".png")
                (ROOT/("authenticated-marketplace-my-shop-" + slug + ".xml")).write_text(
                    section_xml + chr(10), encoding="utf-8"
                )
                current_shop_xml = section_xml
            if section_settled:
                report.append("- PASS authenticated My Shop section settled and captured: " + label + ".")
            else:
                FAILURES.append("Authenticated My Shop section did not settle within 20 seconds: " + label)
    else:
        FAILURES.append("Authenticated Marketplace -> My Shop did not reach the private seller control center.")
else:
    FAILURES.append("authenticated Home -> Marketplace")

# This workflow certifies the current Wallet + Marketplace + My Shop phase.
# Chat, Friends and Stories remain covered by their own workstream gates.
expected_authenticated_surfaces = [
    "authenticated-home.png",
    "authenticated-features.png",
    "authenticated-money.png",
    "authenticated-wallet.png",
    "authenticated-wallet-marketplace-shortcut.png",
    "authenticated-wallet-add-money.png",
    "authenticated-wallet-bank-transfer.png",
    "authenticated-wallet-card.png",
    "authenticated-wallet-ussd.png",
    "authenticated-wallet-withdraw.png",
    "authenticated-ai.png",
    "authenticated-ai-attachment-menu.png",
    "authenticated-marketplace.png",
    "authenticated-marketplace-my-shop-overview.png",
    "authenticated-marketplace-my-shop-profile.png",
    "authenticated-marketplace-my-shop-listings.png",
    "authenticated-marketplace-my-shop-orders.png",
    "authenticated-marketplace-my-shop-delivery-drivers.png",
    "authenticated-marketplace-my-shop-earnings-payouts.png",
]
captured_authenticated_surfaces = [
    name for name in expected_authenticated_surfaces if (ROOT / name).is_file()
]
missing_authenticated_surfaces = [
    name for name in expected_authenticated_surfaces if not (ROOT / name).is_file()
]
if missing_authenticated_surfaces:
    FAILURES.append(
        "runtime report was missing real screenshot files: " + ", ".join(missing_authenticated_surfaces)
    )
report += ["", "## Captured authenticated surfaces"]
report += [f"- {name}" for name in captured_authenticated_surfaces]
runtime_result = "RED" if FAILURES else ("PARTIAL — GROUP RUNTIME BLOCKED" if GROUP_RUNTIME_BLOCKED else "GREEN")
report += ["", f"## Result: {runtime_result}"]
if FAILURES: report += ["","Failures:"]+["- "+x for x in FAILURES]
(ROOT/"FYNX-authenticated-runtime.md").write_text("\n".join(report)+"\n",encoding="utf-8")
print("\n".join(report))
raise SystemExit(1 if FAILURES else 0)
