import asyncio
import os , json
import struct , datetime ,uuid
import shlex

# ROOT_DIR = "./"
CHUNK = 64 * 1024  # 64KB

async def read_exact(reader, n):
    data = b""
    while len(data) < n:
        chunk = await reader.read(n - len(data))
        if not chunk:
            raise ConnectionError("Client disconnected")
        data += chunk
    return data


async def read_message(reader):
    header = await read_exact(reader, 4)
    (length,) = struct.unpack("!I", header)
    return await read_exact(reader, length)


async def send_message(writer, data: bytes):
    writer.write(struct.pack("!I", len(data)) + data)
    await writer.drain()

def get_tree(path:str):
    '''
    'root/player/d12032026/fun.gif'\n
    (['root', 'player', 'd12032026'], 'fun.gif')
    '''
    _  = path.split('/')
    return (_[:-1] , _[-1],) if len(_) > 1 else ("." , _[-1],)

global jobs
jobs = {}

class Job:
    '''
    CROSS THREAD JOB HANDLER
    '''
    job_id = None
    job = None
    ''' job callback '''
    timeout = 100   # ~1 sec

    def __init__(self):
        pass

    def create_job(self):
        ## create job-id
        self.job_id = str(uuid.uuid4())
        ## creatte job
        self.job = self.job_handler(self.job_id)

    async def run_till_complete(self):
        ''' wait till a results are passed or timeout & return result'''
        ## loop till either times-out || value gets returned
        global jobs
        for _ in range(self.timeout):
            result = jobs.get(self.job_id)
            if result: jobs.__delitem__(self.job_id) ; break
            await asyncio.sleep(0.01)
        # print("got duration: ", duration)
        return result

    def job_handler(self, id, register=jobs, val=None): return lambda v , i=id, r=register: r.setdefault(i , v)

global _methods

async def handle_client(reader, writer):
    addr = writer.get_extra_info("peername")
    print(f"[+] Connected: {addr}")
    global _methods
    global jobs

    try:
        while True:
            msg = (await read_message(reader)).decode()
            parts = msg.split()

            match parts[0]:
                case "/convert":
                    _methods.get("convert")()
                    await send_message(writer , b'ok')
                # ---------------- Player Controls ----------------
                case "/set_transform":
                    _ , x , y = parts
                    print(x ,y)
                    _methods.get("video_tranasform")(float(x) , float(y))
                    await send_message(writer , b'ok')
                
                case "/set_source":
                    payload = msg[len("/set_source") :].strip()

                    # Preferred wire format:
                    # /set_source {"url":"...","headers":{"K":"V"},"subs":[],"prepare":true}
                    if payload.startswith("{"):
                        source = json.loads(payload)
                        url = source["url"]
                        headers = source.get("headers") or {}
                        subs = source.get("subs") or []
                        prepare = bool(source.get("prepare", True))
                    else:
                        # Legacy positional format:
                        # /set_source URL '{"K":"V"}' '[{"source":"..."}]' true
                        _, url, headers_text, subs_text, prepare_text = shlex.split(msg)
                        headers = json.loads(headers_text) if headers_text not in ("", "-", "{}") else {}
                        subs = json.loads(subs_text) if subs_text not in ("", "-", "[]") else []
                        prepare = prepare_text.lower() == "true"

                    if not isinstance(headers, dict):
                        raise TypeError("set_source headers must be a JSON object")
                    if not isinstance(subs, list):
                        raise TypeError("set_source subs must be a JSON array")

                    print(headers, subs)
                    _methods.get("setSource")(url, headers, subs, prepare)
                    await send_message(writer, b"ok")

                case "/enable_subtitle":
                    _ , enable = parts
                    _methods.get('enableSubtitle')(bool(enable))
                    await send_message(writer, b"ok")

                case "/disable_subtitle":
                    _ , enable = parts
                    _methods.get('disableSubtitle')(bool(enable))
                    await send_message(writer, b"ok")

                case "/set_subtitle_language":
                    _ , lang = parts
                    _methods.get("setSubtitleLanguage")(str(lang))
                    await send_message(writer, b"ok")

                case "/dump_subtitle":
                    _methods.get("dump_subtitle")()
                    await send_message(writer, b"ok")
                    
                case "/set_metadata":
                    _ , title , artist , artwork = parts
                    _methods.get("setMetadata")(title,artist,artwork)
                    await send_message(writer, b"ok")
                
                case "/play":
                    _methods.get("play")()
                    await send_message(writer, b"ok")

                case "/pause":
                    _methods.get("pause")()
                    await send_message(writer, b"ok")

                case "/stop":
                    _methods.get("stop")()
                    await send_message(writer, b"ok")

                case "/prepare":
                    _methods.get("prepare")()
                    await send_message(writer, b"ok")

                case "/release":
                    _methods.get("release")()
                    await send_message(writer, b"ok")

                case "/seek_to":
                    _, position_ms = parts
                    _methods.get("seek_to")(int(position_ms))
                    await send_message(writer, b"ok")

                case "/seek_to_index":
                    _, mediaItemIndex, positionMs = parts
                    _methods.get("seek_to_index")(int(mediaItemIndex), int(positionMs))
                    await send_message(writer, b"ok")

                case "/seek_to_default":
                    _methods.get("seek_to_Default")()
                    await send_message(writer, b"ok")

                case "/ff":
                    _methods.get("ff")()
                    await send_message(writer, b"ok")

                case "/rewind":
                    _methods.get("rewind")()
                    await send_message(writer, b"ok")

                case "/play_next":
                    _methods.get("play_next")()
                    await send_message(writer, b"ok")

                case "/play_previous":
                    _methods.get("play_previous")()
                    await send_message(writer, b"ok")

                case "/auto_play":
                    _, t = parts
                    _methods.get("auto_play")(t.lower() == "true")
                    await send_message(writer, b"ok")

                # 📖 State Getters
                case "/get_playback_state":
                    task = Job()
                    ## creatte job
                    task.create_job()
                    _methods.get("get_playback_state")(task.job)
                    state = await task.run_till_complete()
                    await send_message(writer, str(state).encode())

                case "/is_playing":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("is_playing")(task.job)
                    playing = await task.run_till_complete()
                    await send_message(writer, json.dumps({"is_playing": playing}).encode())

                case "/is_loading":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("is_loading")(task.job)
                    loading = await task.run_till_complete()
                    await send_message(writer, json.dumps({"is_loading": loading}).encode())

                case "/is_autoplay_on":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("is_autoplayOn")(task.job)
                    autoplay = await task.run_till_complete()
                    await send_message(writer, json.dumps({"is_autoplay_on": autoplay}).encode())

                case "/is_playing_ad":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("isPlayingAd")(task.job)
                    playing_ad = await task.run_till_complete
                    await send_message(writer, json.dumps({"is_playing_ad": playing_ad}).encode())

                # ⏱️ Time / Position
                case "/get_duration":
                    ## create job-id
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("get_duration")(task.job)
                    duration = await task.run_till_complete()
                    # print("got duration: ", duration)
                    await send_message(writer, str(duration).encode())

                case "/get_current_position":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("get_current_position")(task.job)
                    pos = await task.run_till_complete()
                    # print("TCP DEBUG: ", pos)
                    await send_message(writer, str(pos).encode())

                case "/get_buffered_position":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getBufferedPosition")(task.job)
                    pos = await task.run_till_complete()
                    await send_message(writer, str(pos).encode())

                case "/get_buffered_percentage":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getBufferedPercentage")(task.job)
                    perc = await task.run_till_complete()
                    await send_message(writer, str(perc).encode())

                case "/get_total_buffered_duration":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getTotalBufferedDuration")(task.job)
                    dur = await task.run_till_complete()
                    await send_message(writer, str(dur).encode())

                case "/get_content_position":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getContentPosition")(task.job)
                    pos = await task.run_till_complete()
                    await send_message(writer, str(pos).encode())

                case "/get_content_duration":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getContentDuration")(task.job)
                    dur = await task.run_till_complete()
                    await send_message(writer, str(dur).encode())

                # 📋 Playlist / Media Items
                case "/get_media_item_count":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getMediaItemCount")(task.job)
                    count = await task.run_till_complete()
                    await send_message(writer, str(count).encode())

                case "/get_current_media_item_index":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getCurrentMediaItemIndex")(task.job)
                    idx = await task.run_till_complete()
                    await send_message(writer, str(idx).encode())

                case "/get_current_media_item":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getCurrentMediaItem")(task.job)
                    item = await task.run_till_complete()
                    await send_message(writer, json.dumps({"item": str(item)}).encode())

                case "/get_media_item_at":
                    _, index = parts
                    item = _methods.get("getMediaItemAt")(int(index))
                    await send_message(writer, json.dumps({"item": str(item)}).encode())

                case "/has_next_media_item":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("hasNextMediaItem")(task.job)
                    has_next = await task.run_till_complete()
                    await send_message(writer, json.dumps({"has_next": has_next}).encode())

                case "/has_previous_media_item":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("hasPreviousMediaItem")(task.job)
                    has_prev = await task.run_till_complete()
                    await send_message(writer, json.dumps({"has_previous": has_prev}).encode())

                case "/add_media_item":
                    _, item = parts
                    _methods.get("addMediaItem")(item)
                    await send_message(writer, b"ok")

                case "/remove_media_item":
                    _, index = parts
                    _methods.get("removeMediaItem")(int(index))
                    await send_message(writer, b"ok")

                case "/clear_media_items":
                    _methods.get("clearMediaItems")()
                    await send_message(writer, b"ok")

                case "/set_media_item":
                    _, item = parts
                    _methods.get("setMediaItem")(item)
                    await send_message(writer, b"ok")

                # 🔁 Repeat & Shuffle
                case "/get_repeat_mode":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getRepeatMode")(task.job)
                    mode = await task.run_till_complete()
                    await send_message(writer, str(mode).encode())

                case "/set_repeat_mode":
                    _, mode = parts
                    _methods.get("setRepeatMode")(int(mode))
                    await send_message(writer, b"ok")

                case "/get_shuffle_mode_enabled":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getShuffleModeEnabled")(task.job)
                    enabled = await task.run_till_complete()
                    await send_message(writer, json.dumps({"shuffle_enabled": enabled}).encode())

                case "/set_shuffle_mode_enabled":
                    _, enabled = parts
                    _methods.get("setShuffleModeEnabled")(enabled.lower() == "true")
                    await send_message(writer, b"ok")

                # 🔊 Audio
                case "/get_volume":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getVolume")(task.job)
                    vol = await task.run_till_complete()
                    await send_message(writer, str(vol).encode())

                case "/set_volume":
                    _, volume = parts
                    _methods.get("setVolume")(float(volume))
                    await send_message(writer, b"ok")

                case "/is_device_muted":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("isDeviceMuted")(task.job)
                    muted = await task.run_till_complete()
                    await send_message(writer, json.dumps({"muted": muted}).encode())

                case "/set_device_muted":
                    _, muted = parts
                    _methods.get("setDeviceMuted")(muted.lower() == "true")
                    await send_message(writer, b"ok")

                case "/get_device_volume":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getDeviceVolume")(task.job)
                    vol = await task.run_till_complete()
                    await send_message(writer, str(vol).encode())

                case "/set_device_volume":
                    _, volume = parts
                    _methods.get("setDeviceVolume")(int(volume))
                    await send_message(writer, b"ok")

                # 🎬 Video
                case "/get_video_size":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getVideoSize")(task.job)
                    size = await task.run_till_complete()
                    await send_message(writer, json.dumps({"size": str(size)}).encode())

                case "/get_surface_size":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getSurfaceSize")(task.job)
                    size = await task.run_till_complete()
                    await send_message(writer, json.dumps({"size": str(size)}).encode())

                case "/clear_video_surface":
                    _methods.get("clearVideoSurface")()
                    await send_message(writer, b"ok")

                # ⚡ Speed
                case "/get_playback_parameters":
                    task = Job()
                    ## create job
                    task.create_job()
                    _methods.get("getPlaybackParameters")(task.job)
                    params = await task.run_till_complete()
                    await send_message(writer, json.dumps({"params": str(params)}).encode())

                case "/set_playback_parameters":
                    _, params = parts
                    _methods.get("setPlaybackParameters")(params)
                    await send_message(writer, b"ok")

                case "/set_playback_speed":
                    _, speed = parts
                    _methods.get("setPlaybackSpeed")(float(speed))
                    await send_message(writer, b"ok")

                case "/audio_play": 
                    _methods.get("audio_play")()
                    await send_message(writer , b'ok')

                # 
                case "/orientation":
                    _ , ori = parts
                    _methods.get("orientation")(ori) if ori in ["Potrait" , "Landscape"] else None
                    await send_message(writer , b'ok')

                case "/blur":
                    _ , blur = parts
                    _methods.get("blur")(blur)
                    await send_message(writer , b'ok')

                case _:
                    await send_message(writer, b"error:unknown_command")

    except Exception as e:
        print(f"[!] {addr} error:", e)

    finally:
        writer.close()
        await writer.wait_closed()
        print(f"[-] Disconnected: {addr}")





import threading

TCP_PORT = 29763

def start_tcp_server(_ethods):
    def run(_ethods):
        async def main(ethods):
            global _methods
            _methods = dict(ethods)
            print(_methods)
            server = await asyncio.start_server(handle_client, "0.0.0.0", TCP_PORT)
            async with server:
                print("🚀 TCP server running on : ", TCP_PORT)
                await server.serve_forever()

        loop = asyncio.new_event_loop()
        asyncio.set_event_loop(loop)
        try:
            loop.run_until_complete(main(_ethods))
        except KeyboardInterrupt:
            pass
        finally:
            print("lOOP CLOSING...")
            loop.close()

    server_thread = threading.Thread(target=run, args=(_ethods,),daemon=True)
    # Start server in a daemon thread
    server_thread.start()
