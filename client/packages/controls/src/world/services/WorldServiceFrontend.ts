import { apiService } from '@/services/ApiService';

// RGB Color object
/**
 * One epoch of a world.
 *
 * The extra fields beyond epoch/name/description are optional because older
 * worlds were stored without them; the server fills them in where present
 * (worldStatus is applied per epoch by WorldConfigController, parentEpoch
 * drives the weather fallback chain).
 */
export interface WorldEpoch {
  epoch: number;
  name: string;
  title?: string;
  description: string;
  parentEpoch?: number | null;
  worldStatus?: string;
  splashScreen?: string;
  splashScreenAudio?: string;
}

export interface RGBColor {
  r: number;
  g: number;
  b: number;
}

// WorldInfo owner
export interface WorldInfoOwner {
  user: string;
  title: string;
  email?: string;
}

// Environment settings (highly nested)
export interface WorldInfoEnvironment {
  clearColor?: RGBColor;
  cameraMaxZ?: number;
  sunEnabled?: boolean;
  sunTexture?: string;
  sunSize?: number;
  sunAngleY?: number;
  sunElevation?: number;
  sunColor?: RGBColor;
  nightBrightness?: number;
  skyBoxEnabled?: boolean;
  skyBoxMode?: string;
  skyBoxColor?: RGBColor;
  skyBoxTexturePath?: string;
}

// WorldTime settings
export interface WorldInfoWorldTime {
  minuteScaling?: number;
  minutesPerHour?: number;
  hoursPerDay?: number;
  daysPerMonth?: number;
  monthsPerYear?: number;
  currentEra?: number;
  linuxEpocheDeltaMinutes?: number;
}

// WorldInfo settings (nested structure)
export interface WorldInfoSettings {
  maxPlayers?: number;
  allowGuests?: boolean;
  pvpEnabled?: boolean;
  pingInterval?: number;
  allowedMovementModes?: string[];
  defaultMovementMode?: string;
  deadAmbientAudio?: string;
  swimStepAudio?: string;
  environment?: WorldInfoEnvironment;
  worldTime?: WorldInfoWorldTime;
}

// Vector3 position
export interface Vector3 {
  x: number;
  y: number;
  z: number;
}

// Main WorldInfo interface
export interface WorldInfo {
  worldId?: string;
  title?: string;
  description?: string;
  chunkSize?: number;
  hexGridSize?: number;
  worldIcon?: string;
  status?: number;
  seasonStatus?: number;
  seasonProgress?: number;
  createdAt?: string;
  updatedAt?: string;
  editorUrl?: string;
  splashScreen?: string;
  splashScreenAudio?: string;
  start?: Vector3;
  stop?: Vector3;
  owner?: WorldInfoOwner;
  settings?: WorldInfoSettings;
  [key: string]: any;  // Allow additional fields
}

export interface World {
  id: string;
  worldId: string;
  regionId: string;
  title: string;
  description: string;
  publicData: WorldInfo;
  createdAt: string;
  updatedAt: string;
  enabled: boolean;
  parent: string;
  instanceType: string;
  maxPlayersPerInstance: number;
  groundLevel: number;
  oceanLevel: number | null;
  groundBlockType: string;
  seaBlockType: string;
  noiseSeed: number;
  noiseFrequency: number;
  owner: string[];
  editor: string[];
  supporter: string[];
  player: string[];
  publicFlag: boolean;
  universeSync: boolean;
  epoches: WorldEpoch[];
}

export interface WorldRequest {
  worldId: string;
  title: string;
  description?: string;
  publicData?: WorldInfo;
  enabled?: boolean;
  parent?: string;
  instanceType?: string;
  maxPlayersPerInstance?: number;
  owner?: string[];
  editor?: string[];
  supporter?: string[];
  player?: string[];
  groundLevel?: number;
  oceanLevel?: number;
  groundBlockType?: string;
  seaBlockType?: string;
  noiseSeed?: number;
  noiseFrequency?: number;
  epoches?: WorldEpoch[];
}

export interface WorldCreateResponse extends World {
  jobId: string;
}

class WorldServiceFrontend {
  async listWorlds(regionId: string): Promise<World[]> {
    return apiService.get<World[]>(`/control/regions/${regionId}/worlds`);
  }

  async getWorld(regionId: string, worldId: string): Promise<World> {
    return apiService.get<World>(`/control/regions/${regionId}/worlds/${worldId}`);
  }

  async createWorld(regionId: string, request: WorldRequest): Promise<WorldCreateResponse> {
    return apiService.post<WorldCreateResponse>(`/control/regions/${regionId}/worlds`, request);
  }

  async updateWorld(regionId: string, worldId: string, request: WorldRequest): Promise<World> {
    return apiService.put<World>(`/control/regions/${regionId}/worlds/${worldId}`, request);
  }

  async deleteWorld(regionId: string, worldId: string): Promise<{ jobId: string }> {
    return apiService.delete<{ jobId: string }>(`/control/regions/${regionId}/worlds/${worldId}`);
  }

  async createZone(regionId: string, sourceWorldId: string, zoneName: string): Promise<World> {
    return apiService.post<World>(
      `/control/regions/${regionId}/worlds/${sourceWorldId}/zones`,
      { zoneName }
    );
  }

  async duplicateWorld(
    regionId: string,
    sourceWorldId: string,
    targetWorldId: string,
    targetWorldTitle: string
  ): Promise<{ jobId: string; targetWorldId: string; targetWorldTitle: string }> {
    return apiService.post(
      `/control/regions/${regionId}/worlds/${sourceWorldId}/duplicate`,
      { targetWorldId, targetWorldTitle }
    );
  }
}

export const worldServiceFrontend = new WorldServiceFrontend();
