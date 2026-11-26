package org.amdhome.advancedvolumecontrol;

import android.content.Context;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Kia's MicomAudioManager (com.hkmc.media, on every Gen5W unit's bootclasspath), called by reflection.
 * This is the only class that touches Kia's code.
 *
 * Every call here is one the stock Sound Settings app makes (through its own FrameworkManager):
 *   getVolume(stream)               the stream's level, or -1 if this car doesn't have the stream
 *   setVolume(stream, level, 0)     MicomAudioService.setVolumeInternal(stream, level, setMode 2, flags 0):
 *                                   the playing stream changes now, any other is saved for when it plays.
 *                                   The service refuses unknown streams and levels outside min..max.
 *   getSoundSetting(3)              beep on (not 0) or off
 *   setBeepOn() / setBeepOff()
 *   getCurrentStreamType()          the stream playing now
 *   getVolumeGroupInfoMember(group, 6 / 7)   a volume group's min / max
 */
final class Audio {
    private static final String TAG = "advVolCtrl";

    private static final int SOUND_SETTING_BEEP = 3;
    private static final int GROUP_MEMBER_MIN = 6;
    private static final int GROUP_MEMBER_MAX = 7;
    private static final int FALLBACK_MAX_LEVEL = 45;   // Fallback volume for when volume group can't be found

    private final Object audioManager;
    private final Method getVolumeMethod;
    private final Method setVolumeMethod;
    private final Method getSoundSettingMethod;
    private final Method setBeepOnMethod;
    private final Method setBeepOffMethod;
    private final Method getCurrentStreamTypeMethod;
    private final Method getStreamTypeParameterMethod;
    private final Method getVolumeGroupInfoMemberMethod;

    Audio(Context context) throws Exception {
        Class<?> managerClass = Class.forName("com.hkmc.media.MicomAudioManager");
        audioManager = managerClass.getConstructor(Context.class).newInstance(context);
        getVolumeMethod = managerClass.getMethod("getVolume", int.class);
        setVolumeMethod = managerClass.getMethod("setVolume", int.class, int.class, int.class);
        getSoundSettingMethod = managerClass.getMethod("getSoundSetting", int.class);
        setBeepOnMethod = managerClass.getMethod("setBeepOn");
        setBeepOffMethod = managerClass.getMethod("setBeepOff");
        getCurrentStreamTypeMethod = managerClass.getMethod("getCurrentStreamType");
        getStreamTypeParameterMethod = managerClass.getMethod("getStreamTypeParameter", int.class);
        getVolumeGroupInfoMemberMethod = managerClass.getMethod("getVolumeGroupInfoMember", int.class, int.class);
    }

    /** Every stream constant this build knows, name -> stream id (MicomAudioManagerConstant.StreamType). */
    static Map<String, Integer> streamConstants() {
        Map<String, Integer> streamIdsByName = new LinkedHashMap<String, Integer>();
        try {
            Class<?> streamTypeClass = Class.forName("com.hkmc.media.MicomAudioManagerConstant$StreamType");
            for (Field field : streamTypeClass.getFields()) {
                if (field.getType() == int.class && !"MAX".equals(field.getName())) {
                    streamIdsByName.put(field.getName(), field.getInt(null));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "no StreamType constants", e);
        }
        return streamIdsByName;
    }

    /** The stream's level, or -1 if this car doesn't have it (or the call failed). */
    int getLevel(int streamId) {
        try {
            return (Integer) getVolumeMethod.invoke(audioManager, streamId);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Sets the level; false if the service refused it or the call failed. */
    boolean setLevel(int streamId, int level) {
        try {
            Object result = setVolumeMethod.invoke(audioManager, streamId, level, 0);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (Exception e) {
            Log.e(TAG, "setVolume " + streamId + " " + level, e);
            return false;
        }
    }

    boolean isBeepOn() {
        try {
            return (Integer) getSoundSettingMethod.invoke(audioManager, SOUND_SETTING_BEEP) != 0;
        } catch (Exception e) {
            return true;
        }
    }

    void setBeepOn(boolean on) {
        try {
            (on ? setBeepOnMethod : setBeepOffMethod).invoke(audioManager);
        } catch (Exception e) {
            Log.e(TAG, "beep " + on, e);
        }
    }

    /** The stream playing now, or -1. */
    int getPlayingStreamId() {
        try {
            return (Integer) getCurrentStreamTypeMethod.invoke(audioManager);
        } catch (Exception e) {
            return -1;
        }
    }

    /** {min, max} for a stream, from its volume group; {0, 45} if the group can't be found. */
    int[] getLevelRange(int streamId) {
        int volumeGroup = getVolumeGroup(streamId);
        if (volumeGroup >= 0) {
            try {
                int min = (Integer) getVolumeGroupInfoMemberMethod.invoke(audioManager, volumeGroup, GROUP_MEMBER_MIN);
                int max = (Integer) getVolumeGroupInfoMemberMethod.invoke(audioManager, volumeGroup, GROUP_MEMBER_MAX);
                if (max > 0 && min >= 0 && min <= max) return new int[] { min, max };
            } catch (Exception ignored) {
                // fall through to the fallback range
            }
        }
        return new int[] { 0, FALLBACK_MAX_LEVEL };
    }

    /**
     * The stream's volume group, from its StreamTypeParameter: the first int field whose name
     * contains "volumegroup" (and not "mic"). That field name is a guess; -1 if it isn't found.
     */
    private int getVolumeGroup(int streamId) {
        try {
            Object streamParameter = getStreamTypeParameterMethod.invoke(audioManager, streamId);
            if (streamParameter == null) return -1;
            for (Class<?> type = streamParameter.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    String fieldName = field.getName().toLowerCase();
                    if (field.getType() == int.class && fieldName.contains("volumegroup") && !fieldName.contains("mic")) {
                        field.setAccessible(true);
                        return field.getInt(streamParameter);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "volume group of stream " + streamId + ": " + e);
        }
        return -1;
    }
}
