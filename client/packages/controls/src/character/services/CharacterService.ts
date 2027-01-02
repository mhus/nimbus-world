import { apiService } from '@/services/ApiService';
import type { RCharacter } from '@nimbus/shared/generated/entities/RCharacter';
import type { PlayerInfo } from '@nimbus/shared/types/PlayerInfo';
import type { PlayerBackpack } from '@nimbus/shared';
import type { PlayerItem } from '@/types/PlayerItem';

export type { RCharacter, PlayerInfo, PlayerBackpack };

/** A single character, with the details of everything in the backpack and of what is worn */
export interface CharacterDetails extends RCharacter {
  items?: PlayerItem[];
}

// Legacy interface for backwards compatibility
export interface Character {
  id: string;
  userId: string;
  regionId: string;
  name: string;
  display: string;
  createdAt: string;
  skills: Record<string, number>;
}

export interface CharacterRequest {
  userId: string;
  name: string;
  skills?: Record<string, number>;
  publicData?: PlayerInfo;
  backpack?: PlayerBackpack;
  attributes?: Record<string, string>;
  /** What the editor has shown, the character is not saved if that has changed since then */
  loadedBackpack?: PlayerBackpack;
}

export interface SkillRequest {
  skill: string;
  level: number;
}

class CharacterService {
  async listCharacters(regionId: string, userId?: string): Promise<RCharacter[]> {
    const params = userId ? { userId } : {};
    return apiService.get<RCharacter[]>(`/control/regions/${regionId}/characters`, params);
  }

  async getCharacter(regionId: string, characterId: string, userId: string, name: string): Promise<CharacterDetails> {
    return apiService.get<CharacterDetails>(`/control/regions/${regionId}/characters/${characterId}`, { userId, name });
  }

  async createCharacter(regionId: string, request: CharacterRequest): Promise<RCharacter> {
    return apiService.post<RCharacter>(`/control/regions/${regionId}/characters`, request);
  }

  async updateCharacter(
    regionId: string,
    characterId: string,
    userId: string,
    name: string,
    request: CharacterRequest
  ): Promise<CharacterDetails> {
    return apiService.put<CharacterDetails>(
      `/control/regions/${regionId}/characters/${characterId}?userId=${userId}&name=${name}`,
      request
    );
  }

  async deleteCharacter(regionId: string, characterId: string, userId: string, name: string): Promise<void> {
    return apiService.delete<void>(
      `/control/regions/${regionId}/characters/${characterId}?userId=${userId}&name=${name}`
    );
  }

  async setSkill(
    regionId: string,
    characterId: string,
    userId: string,
    name: string,
    skill: string,
    level: number
  ): Promise<RCharacter> {
    return apiService.put<RCharacter>(
      `/control/regions/${regionId}/characters/${characterId}/skills/${skill}?userId=${userId}&name=${name}`,
      { skill, level }
    );
  }

  async incrementSkill(
    regionId: string,
    characterId: string,
    userId: string,
    name: string,
    skill: string,
    delta: number = 1
  ): Promise<RCharacter> {
    return apiService.post<RCharacter>(
      `/control/regions/${regionId}/characters/${characterId}/skills/${skill}/increment?userId=${userId}&name=${name}&delta=${delta}`
    );
  }

  async setSpellWord(
    regionId: string,
    characterId: string,
    userId: string,
    name: string,
    word: string,
    xp: number
  ): Promise<RCharacter> {
    return apiService.put<RCharacter>(
      `/control/regions/${regionId}/characters/${characterId}/spell-words/${word}?userId=${userId}&name=${name}`,
      { word, xp }
    );
  }

  async removeSpellWord(
    regionId: string,
    characterId: string,
    userId: string,
    name: string,
    word: string
  ): Promise<RCharacter> {
    return apiService.delete<RCharacter>(
      `/control/regions/${regionId}/characters/${characterId}/spell-words/${word}?userId=${userId}&name=${name}`
    );
  }
}

export const characterService = new CharacterService();
