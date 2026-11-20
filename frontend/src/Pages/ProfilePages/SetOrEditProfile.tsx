import {
  IMAGE_TOO_LARGE_MESSAGE,
  MAX_TEXT_LENGTH,
  isImageTooLarge,
} from "@/utils/limits";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Form,
  FormControl,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
} from "@/components/ui/form";
import { Input } from "@/components/ui/input";
import { zodResolver } from "@hookform/resolvers/zod";
import { Loader2, Undo, X, ImageIcon, Upload } from "lucide-react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { useUpdateUserProfileWithUploadMutation } from "@/api/users/userApi";
import { useNavigate } from "react-router-dom";
import {
  useEffect,
  useState,
  useRef,
  type ChangeEvent,
  type DragEvent,
} from "react";
import UserAvatar from "@/components/custom/user-avatar";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { applyServerErrors } from "@/utils/errors";

const updateProfileSchema = z.object({
  bioText: z
    .string()
    .max(MAX_TEXT_LENGTH, `Bio must be at most ${MAX_TEXT_LENGTH} characters`)
    .nullable()
    .optional(),
});

type UpdateProfileSchema = z.infer<typeof updateProfileSchema>;

interface SetOrEditProfileProps {
  title: string;
  isEditingProfile: boolean;
}

function SetOrEditProfile({ title, isEditingProfile }: SetOrEditProfileProps) {
  const { loggedInUsername: username, loggedInUser: user } = useCurrentUser();
  const [updateUserProfileWithUpload, { isLoading: isSubmitting, isSuccess }] =
    useUpdateUserProfileWithUploadMutation();

  const navigate = useNavigate();

  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  // A freshly picked file wins; otherwise show the current profile picture
  const displayedImage = previewUrl ?? user?.profilePictureUrl;

  const form = useForm<UpdateProfileSchema>({
    resolver: zodResolver(updateProfileSchema),
    defaultValues: {
      bioText: user?.bioText || "",
    },
  });

  // Update form when user data loads
  useEffect(() => {
    if (user) {
      form.reset({
        bioText: user.bioText || "",
      });
    }
  }, [user, form]);

  async function handleUpdateProfile(data: UpdateProfileSchema) {
    try {
      // No file keeps the current profile picture
      await updateUserProfileWithUpload({
        username: username!,
        // Always sent, so an emptied field clears the bio
        bioText: data.bioText ?? "",
        profileImage: selectedFile ?? undefined,
      }).unwrap();

      // Reset form and state on success
      form.reset({
        bioText: "",
      });
      setSelectedFile(null);
      if (previewUrl) {
        URL.revokeObjectURL(previewUrl);
        setPreviewUrl(null);
      }
      if (fileInputRef.current) fileInputRef.current.value = "";

      navigate("/me");
    } catch (error) {
      // A bio error goes under the input; anything else (403, too-large or
      // non-image file, server down) becomes the banner with the server's message
      applyServerErrors(error, form, Object.keys(updateProfileSchema.shape));
    }
  }

  const serverError = form.formState.errors.root?.server;

  function handleFileSelect(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (file) {
      if (file.type.startsWith("image/")) {
        if (isImageTooLarge(file)) {
          alert(IMAGE_TOO_LARGE_MESSAGE);
          return;
        }
        setSelectedFile(file);
        if (previewUrl) URL.revokeObjectURL(previewUrl);
        const url = URL.createObjectURL(file);
        setPreviewUrl(url);
      } else {
        alert("Please select an image file");
      }
    }
  }

  function handleDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    const file = event.dataTransfer.files[0];
    if (file && file.type.startsWith("image/")) {
      if (isImageTooLarge(file)) {
        alert(IMAGE_TOO_LARGE_MESSAGE);
        return;
      }
      setSelectedFile(file);
      if (previewUrl) URL.revokeObjectURL(previewUrl);
      const url = URL.createObjectURL(file);
      setPreviewUrl(url);
    } else {
      alert("Please drop an image file");
    }
  }

  function handleDragOver(event: React.DragEvent<HTMLDivElement>) {
    event.preventDefault();
  }

  function removeSelectedFile() {
    setSelectedFile(null);
    if (previewUrl) {
      URL.revokeObjectURL(previewUrl);
      setPreviewUrl(null);
    }
    if (fileInputRef.current) {
      fileInputRef.current.value = "";
    }
  }

  // Cleanup preview URL on unmount
  useEffect(() => {
    return () => {
      if (previewUrl) {
        URL.revokeObjectURL(previewUrl);
      }
    };
  }, [previewUrl]);

  return (
    <div className="flex min-h-svh items-center justify-center bg-background px-4 py-10">
      <div className="w-full max-w-lg">
        <Card className="w-full gap-6 rounded-xl border-border shadow-none">
          <CardHeader>
            <div className="flex items-center justify-between gap-3">
              <CardTitle className="text-lg font-semibold">{title}</CardTitle>
              <div className="flex shrink-0 items-center gap-1">
                {isEditingProfile && (
                  <Button
                    className="h-8 cursor-pointer rounded-lg border-0 bg-secondary px-3 text-sm font-semibold text-secondary-foreground shadow-none hover:bg-secondary/80 dark:bg-secondary dark:hover:bg-secondary/80"
                    onClick={() => navigate("/me")}
                  >
                    <Undo />
                    Back
                  </Button>
                )}
              </div>
            </div>
          </CardHeader>
          <CardContent>
            <Form {...form}>
              <form
                onSubmit={form.handleSubmit(handleUpdateProfile)}
                className="space-y-5"
              >
                {/* Bio Field */}
                <FormField
                  control={form.control}
                  name="bioText"
                  render={({ field }) => (
                    <FormItem>
                      <FormLabel>Bio</FormLabel>
                      <FormControl>
                        <Input
                          placeholder="Enter Bio"
                          maxLength={MAX_TEXT_LENGTH}
                          {...field}
                          disabled={isSubmitting}
                          type="text"
                          value={field.value ?? ""}
                        />
                      </FormControl>
                      <FormMessage />
                    </FormItem>
                  )}
                />

                {/* Profile Picture Upload */}
                <div className="space-y-2">
                  <FormLabel>Profile Picture</FormLabel>
                  <div
                    className="cursor-pointer rounded-lg border-2 border-dashed border-border p-8 text-center transition-colors hover:border-muted-foreground/50 hover:bg-muted/40"
                    onDrop={handleDrop}
                    onDragOver={handleDragOver}
                    onClick={() => fileInputRef.current?.click()}
                  >
                    {selectedFile ? (
                      <div className="space-y-2">
                        <ImageIcon className="mx-auto size-10 text-muted-foreground" />
                        <p className="text-sm text-muted-foreground">
                          {selectedFile.name}
                        </p>
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          onClick={(e) => {
                            e.stopPropagation();
                            removeSelectedFile();
                          }}
                        >
                          <X className="size-4" />
                          Remove
                        </Button>
                      </div>
                    ) : (
                      <div className="space-y-2">
                        <Upload className="mx-auto size-10 text-muted-foreground" />
                        <p className="text-sm text-muted-foreground">
                          Drag and drop an image here, or click to select
                        </p>
                        <p className="text-xs text-muted-foreground/80">
                          PNG, JPG, GIF up to 5MB
                        </p>
                      </div>
                    )}
                  </div>
                  <input
                    ref={fileInputRef}
                    type="file"
                    accept="image/*"
                    onChange={handleFileSelect}
                    className="hidden"
                  />
                </div>

                {/* Image Preview */}
                <div className="flex justify-center pt-1">
                  <UserAvatar
                    src={displayedImage}
                    alt="Preview"
                    className="size-32 rounded-full border border-border object-cover"
                  />
                </div>

                {/* Submit Button */}
                <Button
                  type="submit"
                  disabled={isSubmitting}
                  className="h-10 w-full cursor-pointer rounded-lg bg-sky-500 font-semibold text-white hover:bg-sky-600"
                >
                  {isSubmitting ? (
                    <>
                      <Loader2 className="size-4 animate-spin" />
                      Updating...
                    </>
                  ) : isEditingProfile ? (
                    "Update Profile"
                  ) : (
                    "Set Up Profile"
                  )}
                </Button>

                {serverError && (
                  <div className="rounded-md border border-destructive/30 bg-destructive/10 px-3 py-2.5 text-sm text-destructive">
                    {serverError.message}
                  </div>
                )}

                {isSuccess && (
                  <div className="rounded-md border border-emerald-500/30 bg-emerald-500/10 px-3 py-2.5 text-sm text-emerald-700 dark:text-emerald-400">
                    {isEditingProfile
                      ? "Profile updated successfully!"
                      : "Profile set successfully!"}
                  </div>
                )}
              </form>
            </Form>
          </CardContent>
        </Card>
        {!isEditingProfile && (
          <Button
            className="mx-auto mt-4 flex h-9 cursor-pointer rounded-lg bg-transparent px-4 font-semibold text-sky-500 shadow-none hover:bg-accent hover:text-sky-600 dark:hover:text-sky-400"
            onClick={() => navigate("/me")}
          >
            Skip for now
          </Button>
        )}
      </div>
    </div>
  );
}

export default SetOrEditProfile;
