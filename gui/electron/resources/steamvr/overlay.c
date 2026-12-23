// BOBvr dans le menu de SteamVR : cree un onglet du menu, y affiche les images
// de la fenetre de BOBvr et renvoie les gestes du laser. Lance par
// electron/main/steamvr-overlay.ts. Programme a part : si SteamVR le ferme ou
// s'il plante, BOBvr continue.
//
// entree standard : images [largeur u32][hauteur u32][pixels BGRA]
// sortie standard : "shown" "hidden" "move x y" "down" "up" "scroll dx dy"
//                   (x et y de 0 a 1, depuis le haut a gauche)
//
// Compiler, avec openvr_capi.h de https://github.com/ValveSoftware/openvr v2.5.1 :
// x86_64-w64-mingw32-gcc -O2 -s -mwindows -o BOBvr-SteamVR.exe overlay.c -ld3d11 -ldxgi -luuid
#define COBJMACROS
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <dxgi.h>
#include <fcntl.h>
#include <io.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <tlhelp32.h>
#include "openvr_capi.h"

#define MAX_SIDE 8192

typedef intptr_t (*InitFn)(EVRInitError *, EVRApplicationType);
typedef void (*ShutdownFn)(void);
typedef intptr_t (*InterfaceFn)(const char *, EVRInitError *);
static InitFn vrInit;
static ShutdownFn vrShutdown;
static InterfaceFn vrInterface;

static CRITICAL_SECTION lock;
static uint8_t *frame; // derniere image recue
static uint32_t frameW, frameH;
static bool frameNew;
static HANDLE frameReady; // reveille la boucle des qu'une image arrive

static void say(const char *text) {
	fputs(text, stdout);
	fflush(stdout);
}

// BOBvr ferme (ou plante) : l'entree se termine, le programme aussi
static DWORD WINAPI readFrames(void *unused) {
	(void)unused;
	uint32_t size[2];
	uint8_t *buffer = NULL;
	while (fread(size, 4, 2, stdin) == 2) {
		if (!size[0] || !size[1] || size[0] > MAX_SIDE || size[1] > MAX_SIDE) break;
		size_t bytes = (size_t)size[0] * size[1] * 4;
		uint8_t *bigger = realloc(buffer, bytes);
		if (!bigger) break;
		buffer = bigger;
		if (fread(buffer, 1, bytes, stdin) != bytes) break;
		EnterCriticalSection(&lock);
		uint8_t *old = frame;
		frame = buffer;
		frameW = size[0];
		frameH = size[1];
		frameNew = TRUE;
		LeaveCriticalSection(&lock);
		SetEvent(frameReady);
		buffer = old;
	}
	ExitProcess(0);
}

// VR_Init demarrerait SteamVR : on attend qu'il soit deja lance
static bool steamVrRunning(void) {
	PROCESSENTRY32 entry = {.dwSize = sizeof entry};
	HANDLE snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
	if (snapshot == INVALID_HANDLE_VALUE) return FALSE;
	bool found = FALSE;
	for (BOOL ok = Process32First(snapshot, &entry); ok && !found; ok = Process32Next(snapshot, &entry))
		found = !_stricmp(entry.szExeFile, "vrserver.exe");
	CloseHandle(snapshot);
	return found;
}

static void *fnTable(const char *version) {
	char name[64];
	EVRInitError error = 0;
	snprintf(name, sizeof name, "FnTable:%s", version);
	void *table = (void *)vrInterface(name, &error);
	return error ? NULL : table;
}

// Carte graphique du casque (un PC peut en avoir deux)
static ID3D11Device *createDevice(struct VR_IVRSystem_FnTable *vrSystem, ID3D11DeviceContext **context) {
	int32_t index = -1;
	IDXGIFactory1 *factory = NULL;
	IDXGIAdapter1 *adapter = NULL;
	ID3D11Device *device = NULL;
	vrSystem->GetDXGIOutputInfo(&index);
	if (index >= 0 && SUCCEEDED(CreateDXGIFactory1(&IID_IDXGIFactory1, (void **)&factory)))
		IDXGIFactory1_EnumAdapters1(factory, index, &adapter);
	D3D11CreateDevice((IDXGIAdapter *)adapter, adapter ? D3D_DRIVER_TYPE_UNKNOWN : D3D_DRIVER_TYPE_HARDWARE, NULL,
		D3D11_CREATE_DEVICE_BGRA_SUPPORT, NULL, 0, D3D11_SDK_VERSION, &device, NULL, context);
	if (adapter) IDXGIAdapter1_Release(adapter);
	if (factory) IDXGIFactory1_Release(factory);
	return device;
}

static void session(struct VR_IVRSystem_FnTable *vrSystem, struct VR_IVROverlay_FnTable *overlay, char *icon) {
	VROverlayHandle_t menu, thumbnail;
	EVROverlayError error = overlay->CreateDashboardOverlay("dev.slimevr.bobvr09.menu", "BOBvr", &menu, &thumbnail);
	if (error) {
		fprintf(stderr, "CreateDashboardOverlay: %d\n", error);
		return;
	}
	overlay->SetOverlayFromFile(thumbnail, icon);
	overlay->SetOverlayWidthInMeters(menu, 2.8f);
	overlay->SetOverlayInputMethod(menu, VROverlayInputMethod_Mouse);
	overlay->SetOverlayFlag(menu, VROverlayFlags_SendVRDiscreteScrollEvents, TRUE);
	overlay->SetOverlayFlag(menu, VROverlayFlags_IgnoreTextureAlpha, TRUE);

	ID3D11DeviceContext *context = NULL;
	ID3D11Texture2D *texture = NULL;
	ID3D11Device *device = createDevice(vrSystem, &context);
	if (!device) {
		fprintf(stderr, "D3D11 device failed\n");
		return;
	}

	uint32_t width = 0, height = 0;
	bool visible = FALSE, running = TRUE;
	struct VREvent_t event;
	while (running) {
		while (vrSystem->PollNextEvent(&event, sizeof event))
			if (event.eventType == EVREventType_VREvent_Quit) running = FALSE;
		while (overlay->PollNextOverlayEvent(menu, &event, sizeof event)) {
			char line[80];
			struct VREvent_Mouse_t mouse = event.data.mouse;
			switch (event.eventType) {
			case EVREventType_VREvent_Quit:
				running = FALSE;
				break;
			case EVREventType_VREvent_MouseMove:
			case EVREventType_VREvent_MouseButtonDown:
			case EVREventType_VREvent_MouseButtonUp:
				if (!width) break;
				// SteamVR compte y depuis le bas
				snprintf(line, sizeof line, "move %.5f %.5f\n", mouse.x / width, 1 - mouse.y / height);
				say(line);
				if (event.eventType != EVREventType_VREvent_MouseMove && mouse.button == EVRMouseButton_VRMouseButton_Left)
					say(event.eventType == EVREventType_VREvent_MouseButtonDown ? "down\n" : "up\n");
				break;
			case EVREventType_VREvent_ScrollDiscrete:
				snprintf(line, sizeof line, "scroll %.3f %.3f\n", event.data.scroll.xdelta, event.data.scroll.ydelta);
				say(line);
				break;
			}
		}

		bool now = overlay->IsOverlayVisible(menu);
		if (now != visible) say(now ? "shown\n" : "hidden\n");
		visible = now;

		EnterCriticalSection(&lock);
		if (frameNew) {
			frameNew = FALSE;
			if (!texture || frameW != width || frameH != height) {
				if (texture) ID3D11Texture2D_Release(texture);
				texture = NULL;
				width = frameW;
				height = frameH;
				D3D11_TEXTURE2D_DESC desc = {
					.Width = width, .Height = height, .MipLevels = 1, .ArraySize = 1,
					.Format = DXGI_FORMAT_B8G8R8A8_UNORM, .SampleDesc.Count = 1,
					.Usage = D3D11_USAGE_DEFAULT, .BindFlags = D3D11_BIND_SHADER_RESOURCE,
				};
				ID3D11Device_CreateTexture2D(device, &desc, NULL, &texture);
				struct HmdVector2_t scale = {{(float)width, (float)height}};
				overlay->SetOverlayMouseScale(menu, &scale);
			}
			if (texture) {
				ID3D11DeviceContext_UpdateSubresource(context, (ID3D11Resource *)texture, 0, NULL, frame, width * 4, 0);
				ID3D11DeviceContext_Flush(context);
				struct Texture_t shown = {texture, ETextureType_TextureType_DirectX, EColorSpace_ColorSpace_Auto};
				error = overlay->SetOverlayTexture(menu, &shown);
				if (error) fprintf(stderr, "SetOverlayTexture: %d\n", error);
			}
		}
		LeaveCriticalSection(&lock);
		WaitForSingleObject(frameReady, visible ? 11 : 100);
	}

	if (visible) say("hidden\n");
	if (texture) ID3D11Texture2D_Release(texture);
	ID3D11DeviceContext_Release(context);
	ID3D11Device_Release(device);
	vrSystem->AcknowledgeQuit_Exiting();
}

int main(void) {
	char folder[MAX_PATH], path[MAX_PATH + 32], icon[(MAX_PATH + 32) * 3];
	wchar_t wide[MAX_PATH + 32];
	_setmode(_fileno(stdin), _O_BINARY);
	_setmode(_fileno(stdout), _O_BINARY);

	// Chemin de l'icone en UTF-8 pour SteamVR (le dossier peut avoir des accents)
	GetModuleFileNameW(NULL, wide, MAX_PATH);
	wcscpy(wcsrchr(wide, L'\\') + 1, L"icon.png");
	WideCharToMultiByte(CP_UTF8, 0, wide, -1, icon, sizeof icon, NULL, NULL);
	GetModuleFileNameA(NULL, folder, MAX_PATH);
	*strrchr(folder, '\\') = 0;
	snprintf(path, sizeof path, "%s\\openvr_api.dll", folder);

	HMODULE dll = LoadLibraryA(path);
	if (!dll) {
		fprintf(stderr, "openvr_api.dll missing\n");
		return 1;
	}
	vrInit = (InitFn)GetProcAddress(dll, "VR_InitInternal");
	vrShutdown = (ShutdownFn)GetProcAddress(dll, "VR_ShutdownInternal");
	vrInterface = (InterfaceFn)GetProcAddress(dll, "VR_GetGenericInterface");
	if (!vrInit || !vrShutdown || !vrInterface) return 1;

	InitializeCriticalSection(&lock);
	frameReady = CreateEventW(NULL, FALSE, FALSE, NULL);
	CreateThread(NULL, 0, readFrames, NULL, 0, NULL);

	for (;; Sleep(3000)) {
		if (!steamVrRunning()) continue;
		EVRInitError error = 0;
		vrInit(&error, EVRApplicationType_VRApplication_Overlay);
		if (error) continue; // SteamVR demarre encore
		struct VR_IVRSystem_FnTable *vrSystem = fnTable(IVRSystem_Version);
		struct VR_IVROverlay_FnTable *overlay = fnTable(IVROverlay_Version);
		if (vrSystem && overlay) session(vrSystem, overlay, icon);
		vrShutdown();
		// Attendre la fin de SteamVR, sinon VR_Init le relancerait
		while (steamVrRunning()) Sleep(1000);
	}
}
